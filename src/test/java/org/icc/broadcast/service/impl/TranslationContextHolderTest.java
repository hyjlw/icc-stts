package org.icc.broadcast.service.impl;

import org.icc.broadcast.config.HunyuanConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class TranslationContextHolderTest {

    private HunyuanConfig config;
    private TranslationContextHolder holder;

    @BeforeEach
    public void setUp() {
        config = new HunyuanConfig();
        holder = new TranslationContextHolder(config);
    }

    @Test
    public void keepsOnlyLatestSentences() {
        for (int i = 1; i <= 5; i++) {
            holder.add("s1", "en-US", "src" + i, "dst" + i);
        }

        List<TranslationContextHolder.Entry> context = holder.get("s1", "en-US");
        assertEquals(3, context.size());
        assertEquals("src3", context.get(0).source());
        assertEquals("dst5", context.get(2).translation());
    }

    @Test
    public void dropsContextWhenSessionOrLangChanges() {
        holder.add("s1", "en-US", "src1", "dst1");

        assertTrue(holder.get("s2", "en-US").isEmpty());
        holder.add("s1", "en-US", "src1", "dst1");
        assertTrue(holder.get("s1", "my-MM").isEmpty());
    }

    @Test
    public void keepsSourceWhenTranslationFailed() {
        holder.add("s1", "en-US", "src1", null);

        List<TranslationContextHolder.Entry> context = holder.get("s1", "en-US");
        assertEquals(1, context.size());
        assertNull(context.get(0).translation());
    }

    @Test
    public void disabledWhenSizeIsZero() {
        config.setContextSize(0);
        holder.add("s1", "en-US", "src1", "dst1");

        assertTrue(holder.get("s1", "en-US").isEmpty());
    }

    @Test
    public void clearRemovesContext() {
        holder.add("s1", "en-US", "src1", "dst1");
        holder.clear();

        assertTrue(holder.get("s1", "en-US").isEmpty());
    }
}
