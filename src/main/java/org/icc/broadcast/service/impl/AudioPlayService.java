package org.icc.broadcast.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.icc.broadcast.config.AudioPlayConfig;
import org.icc.broadcast.dto.AudioByteInfo;
import org.icc.broadcast.dto.AudioInfo;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.sound.sampled.*;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
@RequiredArgsConstructor
public class AudioPlayService {
//    private final PriorityBlockingQueue<AudioByteInfo> concurrentLinkedQueue = new PriorityBlockingQueue<>(100000,
//            (o1, o2) -> {
//                int c = Math.toIntExact(o1.getTimestamp() - o2.getTimestamp());
//
//                if(c == 0) {
//                    c = Math.toIntExact(o1.getSeq() - o2.getSeq());
//                }
//
//                return c;
//            }
//        );

    private final LinkedBlockingQueue<AudioByteInfo> concurrentLinkedQueue = new LinkedBlockingQueue<>(100000);

    private final static int BUFFER_SIZE = 1280;
    private final static int SAMPLE_RATE = 16000;
    private final static int BITS_PER_SAMPLE = 16;
    private final static int CHANNELS = 1;
    private final static int FRAME_SIZE = BITS_PER_SAMPLE / 8 * CHANNELS;
    // 10ms at 16kHz
    private final static int DEFAULT_FADE_SAMPLES = SAMPLE_RATE / 100;
    // 20ms of silence per write
    private final static byte[] SILENCE = new byte[SAMPLE_RATE * FRAME_SIZE / 50];
    // keep about 60ms queued in the device so it never underruns
    private final static int MIN_BUFFERED_BYTES = SILENCE.length * 3;
    private final static long POLL_INTERVAL_MS = 10;

    private final static AudioFormat PLAY_FORMAT = new AudioFormat(
            SAMPLE_RATE, // Sample rate (samples per second)
            BITS_PER_SAMPLE,    // Bits per sample
            CHANNELS,     // Number of channels (1 for mono, 2 for stereo)
            true,  // Signed (true for signed PCM, false for unsigned)
            false  // Big endian (true for big endian, false for little endian)
    );

    private  DataLine.Info info;
    private  SourceDataLine line;

    @Setter
    private int audioFileCount = 0;
    @Setter
    private volatile boolean validToPlay = false;

    private final AudioPlayConfig audioPlayConfig;

    public void playAudio(AudioInfo audioInfo) {
        log.info("start to play audio: {}", audioInfo);

        String filePath = audioInfo.getFilePath();
//        if(StringUtils.isBlank(filePath)) {
//            filePath = audioInfo.getFilePath();
//        }

        File destAudioFile = new File(filePath);
        if (!destAudioFile.exists()) {
            log.warn("audio file: {} does not exist", filePath);
            return;
        }

        try (AudioInputStream ais = openPcmStream(destAudioFile)) {
            byte[] pcm = ais.readAllBytes();
            pcm = Arrays.copyOf(pcm, pcm.length - pcm.length % FRAME_SIZE);

            applyFade(pcm);

            int seq = 0;
            for (int offset = 0; offset < pcm.length; offset += BUFFER_SIZE) {
                byte[] copiedBytes = Arrays.copyOfRange(pcm, offset, Math.min(offset + BUFFER_SIZE, pcm.length));

                AudioByteInfo audioByteInfo = AudioByteInfo.builder()
                        .timestamp(audioInfo.getTimestamp())
                        .seq(seq++)
                        .bytes(copiedBytes)
                        .build();

                concurrentLinkedQueue.put(audioByteInfo);
            }

            audioFileCount++;

            // default set to 5
            if(!validToPlay && audioFileCount > audioPlayConfig.getMinFileCount()) {
                validToPlay = true;
            }
        } catch (IOException | UnsupportedAudioFileException | IllegalArgumentException | InterruptedException e) {
            log.error("read audio: {} bytes error", filePath, e);
        }
    }

    /**
     * WAV files carry a RIFF header that must not reach the line as samples,
     * so decode through AudioSystem and convert to the line format if needed.
     */
    private AudioInputStream openPcmStream(File audioFile) throws IOException, UnsupportedAudioFileException {
        AudioInputStream ais = AudioSystem.getAudioInputStream(audioFile);
        AudioFormat srcFormat = ais.getFormat();
        if (PLAY_FORMAT.matches(srcFormat)) {
            return ais;
        }

        log.warn("audio file: {} format {} differs from play format {}, converting", audioFile, srcFormat, PLAY_FORMAT);
        return AudioSystem.getAudioInputStream(PLAY_FORMAT, ais);
    }

    /**
     * Linear fade-in/out on 16-bit little-endian mono samples, so every clip starts
     * and ends at zero amplitude and no click is produced at clip boundaries.
     */
    private void applyFade(byte[] pcm) {
        int totalSamples = pcm.length / FRAME_SIZE;
        if (totalSamples == 0) {
            return;
        }

        Integer lowVolumeSegCount = audioPlayConfig.getLowVolumeSegCount();
        int fadeInSamples = lowVolumeSegCount != null && lowVolumeSegCount > 0
                ? lowVolumeSegCount * BUFFER_SIZE / FRAME_SIZE
                : DEFAULT_FADE_SAMPLES;
        fadeInSamples = Math.min(fadeInSamples, totalSamples);
        int fadeOutSamples = Math.min(DEFAULT_FADE_SAMPLES, totalSamples);

        for (int i = 0; i < fadeInSamples; i++) {
            scaleSample(pcm, i, (double) i / fadeInSamples);
        }
        for (int i = 0; i < fadeOutSamples; i++) {
            scaleSample(pcm, totalSamples - 1 - i, (double) i / fadeOutSamples);
        }
    }

    private static void scaleSample(byte[] pcm, int sampleIndex, double gain) {
        int pos = sampleIndex * FRAME_SIZE;
        short sample = (short) ((pcm[pos] & 0xFF) | (pcm[pos + 1] << 8));
        int scaled = (int) Math.round(sample * gain);
        pcm[pos] = (byte) scaled;
        pcm[pos + 1] = (byte) (scaled >> 8);
    }


    @PostConstruct
    public void doPlayAudio() {
        AudioFormat audioFormat = PLAY_FORMAT;

        try {
            info = new DataLine.Info(SourceDataLine.class, audioFormat);
            line = (SourceDataLine) AudioSystem.getLine(info);

            line.open(audioFormat);
            line.start();

            new Thread(() -> {
                for (;;) {
                    try {
                        AudioByteInfo audioInfo = validToPlay
                                ? concurrentLinkedQueue.poll(POLL_INTERVAL_MS, TimeUnit.MILLISECONDS)
                                : null;
                        if (audioInfo != null) {
                            this.doPlayAudio2(audioInfo);
                            continue;
                        }

                        // keep the device fed with silence, but only a little ahead of playback,
                        // otherwise queued silence delays the next real clip
                        int buffered = line.getBufferSize() - line.available();
                        if (buffered < MIN_BUFFERED_BYTES) {
                            line.write(SILENCE, 0, SILENCE.length);
                        } else if (!validToPlay) {
                            TimeUnit.MILLISECONDS.sleep(POLL_INTERVAL_MS);
                        }
                    } catch (InterruptedException e) {
                        log.error("take audio info error", e);
                    }
                }
            }).start();
        } catch (LineUnavailableException e) {
            log.error("create audio line error", e);

            if(line != null) {
                line.drain(); // Ensures all buffered data is played
                line.stop();
                line.close();
            }
        }
    }

    private void doPlayAudio2(AudioByteInfo audioInfo) {
        byte[] bytes = audioInfo.getBytes();

        // SourceDataLine rejects writes that are not a whole number of frames
        int frameSize = line.getFormat().getFrameSize();
        int rest = bytes.length % frameSize;
        if(rest > 0) {
            bytes = Arrays.copyOf(bytes, bytes.length + frameSize - rest);
        }

        line.write(bytes, 0, bytes.length);
    }

}
