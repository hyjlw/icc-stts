package org.icc.broadcast.service.impl;

import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.icc.broadcast.config.HunyuanConfig;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * Keeps the most recent sentences of the current broadcast session, so the translator
 * can resolve pronouns, names and terms from what was said just before.
 */
@Service
@RequiredArgsConstructor
public class TranslationContextHolder {

    private final HunyuanConfig hunyuanConfig;

    private final Deque<Entry> entries = new ArrayDeque<>();
    private String contextKey;
    private long lastUpdateTime;

    public synchronized List<Entry> get(String sessionId, String destLang) {
        if (contextSize() <= 0 || !Objects.equals(contextKey, buildKey(sessionId, destLang)) || isExpired()) {
            entries.clear();
            return List.of();
        }

        return List.copyOf(entries);
    }

    /**
     * @param translation null when the sentence was not translated, only the source is kept then
     */
    public synchronized void add(String sessionId, String destLang, String source, String translation) {
        int size = contextSize();
        if (size <= 0 || StringUtils.isBlank(source)) {
            return;
        }

        String key = buildKey(sessionId, destLang);
        if (!Objects.equals(contextKey, key) || isExpired()) {
            entries.clear();
            contextKey = key;
        }

        entries.addLast(new Entry(source.trim(), StringUtils.trimToNull(translation)));
        while (entries.size() > size) {
            entries.removeFirst();
        }
        lastUpdateTime = System.currentTimeMillis();
    }

    public synchronized void clear() {
        entries.clear();
        contextKey = null;
        lastUpdateTime = 0;
    }

    private boolean isExpired() {
        Integer maxGapSeconds = hunyuanConfig.getContextMaxGapSeconds();
        if (maxGapSeconds == null || maxGapSeconds <= 0 || lastUpdateTime == 0) {
            return false;
        }
        return System.currentTimeMillis() - lastUpdateTime > maxGapSeconds * 1000L;
    }

    private int contextSize() {
        Integer size = hunyuanConfig.getContextSize();
        return size == null ? 0 : size;
    }

    private static String buildKey(String sessionId, String destLang) {
        return sessionId + "|" + destLang;
    }

    public record Entry(String source, String translation) {
    }
}
