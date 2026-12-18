package org.icc.broadcast.service.impl;

import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson2.JSON;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.icc.broadcast.dto.AudioByteInfo;
import org.icc.broadcast.dto.AudioInfo;
import org.icc.broadcast.dto.PushAudioInfo;
import org.icc.broadcast.service.AudioProcessService;
import org.icc.broadcast.ws.SocketMsg;
import org.springframework.stereotype.Service;

import java.util.ArrayList;

@Service
@Slf4j
@RequiredArgsConstructor
public class RawAudioProcessService implements AudioProcessService {

    private final AudioTranslationService audioTranslationService;

    @Setter
    private volatile String destLang;
    @Setter
    private volatile String destLangModel;
    @Setter
    private volatile String sessionId;
    @Setter
    private volatile String provider;

    @Override
    public void handleSocketMsg(SocketMsg socketMsg) {
        if (socketMsg == null || socketMsg.getData() == null) {
            log.warn("socket message has no data, skip");
            return;
        }

        PushAudioInfo pushAudioInfo = JSONObject.parseObject(JSON.toJSONString(socketMsg.getData()), PushAudioInfo.class);
        if (pushAudioInfo == null) {
            log.warn("socket message data cannot be parsed, skip");
            return;
        }

        AudioInfo audioInfo = AudioInfo.builder()
                .serialId(pushAudioInfo.getSerialId())
                .segmentId(pushAudioInfo.getSegmentId())
                .sessionId(sessionId)
                .srcLang(pushAudioInfo.getSrcLang())
                .destLang(destLang)
                .destModel(destLangModel)
                .provider(provider)
                .rawText(pushAudioInfo.getText())
                .timestamp(resolveTimestamp(pushAudioInfo, socketMsg))
                .audioMetas(new ArrayList<>())
                .times(new ArrayList<>())
                .build();

        audioTranslationService.translateAudio(audioInfo);
    }

    /**
     * The payload timestamp is optional. Fall back to the envelope timestamp,
     * then to the local clock, so a missing value is never unboxed into the primitive field.
     */
    private long resolveTimestamp(PushAudioInfo pushAudioInfo, SocketMsg socketMsg) {
        if (pushAudioInfo.getTimestamp() != null) {
            return pushAudioInfo.getTimestamp();
        }
        if (socketMsg.getTimestamp() > 0) {
            return socketMsg.getTimestamp();
        }
        return System.currentTimeMillis();
    }
}
