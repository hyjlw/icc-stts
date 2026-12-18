package org.icc.broadcast.service.impl;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.icc.broadcast.config.HunyuanConfig;
import org.icc.broadcast.config.LangMapConfig;
import org.icc.broadcast.dto.SpeechResult;
import org.icc.broadcast.dto.hunyuan.ChatCompletionReq;
import org.icc.broadcast.dto.hunyuan.ChatCompletionResp;
import org.icc.broadcast.dto.hunyuan.ChatMessage;
import org.icc.broadcast.exception.BizException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class HunyuanTranslateService {

    private static final int MIN_LEAK_CHECK_LENGTH = 8;

    @Getter
    private String provider = "hunyuan";

    private final HunyuanConfig hunyuanConfig;
    private final LangMapConfig langMapConfig;
    private final RestTemplate restTemplate;

    public SpeechResult translateText(String srcLang, String destLang, String text) {
        return translateText(srcLang, destLang, text, List.of());
    }

    public SpeechResult translateText(String srcLang, String destLang, String text,
                                      List<TranslationContextHolder.Entry> context) {
        log.info("start to hunyuan translate: {}->{}, {}, context size: {}", srcLang, destLang, text, context.size());

        String errMsg = "success";
        SpeechResult speechResult = SpeechResult.builder()
                .srcLang(srcLang)
                .startTime(System.currentTimeMillis())
                .text("")
                .errMsg("")
                .success(false)
                .build();

        try {
            if (StringUtils.isBlank(text)) {
                throw new BizException("translation text is empty");
            }

            String destLangText = resolveLangName(destLang);

            String translatedText = null;
            if (!context.isEmpty()) {
                translatedText = requestTranslation(buildContextMessages(destLangText, text, context), destLangText);
                if (containsContextTranslation(translatedText, context)) {
                    log.warn("hunyuan translated the context as well, retry without context: {}", translatedText);
                    translatedText = null;
                }
            }

            if (StringUtils.isBlank(translatedText)) {
                translatedText = requestTranslation(buildMessages(destLangText, text), destLangText);
            }

            if (StringUtils.isNotBlank(translatedText)) {
                speechResult.setText(translatedText.trim());
                speechResult.setSuccess(true);
            } else {
                errMsg = "No translated content from hunyuan";
            }
        } catch (Exception e) {
            log.error("hunyuan translate from src: {} to dest: {} error", srcLang, destLang, e);
            errMsg = e.getMessage();
        } finally {
            speechResult.setErrMsg(errMsg);
            speechResult.setEndTime(System.currentTimeMillis());
        }

        return speechResult;
    }

    private List<ChatMessage> buildMessages(String destLangText, String text) {
        String systemPrompt = hunyuanConfig.getSystemPrompt().replace("{destLang}", destLangText);

        return List.of(
                ChatMessage.builder().role("system").content(systemPrompt).build(),
                ChatMessage.builder().role("user").content(text).build()
        );
    }

    /**
     * hunyuan-mt is a single-turn translation model, so the context goes into one user message
     * instead of a chat history, otherwise it tends to translate the history again.
     */
    private List<ChatMessage> buildContextMessages(String destLangText, String text,
                                                   List<TranslationContextHolder.Entry> context) {
        StringBuilder contextText = new StringBuilder();
        for (int i = 0; i < context.size(); i++) {
            TranslationContextHolder.Entry entry = context.get(i);
            if (i > 0) {
                contextText.append('\n');
            }
            contextText.append(i + 1).append(". ").append(entry.source());
            if (StringUtils.isNotBlank(entry.translation())) {
                contextText.append("\n   ").append(entry.translation());
            }
        }

        String prompt = hunyuanConfig.getContextPrompt()
                .replace("{context}", contextText)
                .replace("{destLang}", destLangText)
                .replace("{text}", text);

        return List.of(ChatMessage.builder().role("user").content(prompt).build());
    }

    private String requestTranslation(List<ChatMessage> messages, String destLangText) {
        ChatCompletionReq req = ChatCompletionReq.builder()
                .model(hunyuanConfig.getModel())
                .messages(messages)
                .temperature(hunyuanConfig.getTemperature())
                .maxTokens(hunyuanConfig.getMaxTokens())
                .build();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));

        ResponseEntity<ChatCompletionResp> response = restTemplate.exchange(
                hunyuanConfig.getUrl(),
                HttpMethod.POST,
                new HttpEntity<>(req, headers),
                ChatCompletionResp.class
        );

        String translatedText = extractContent(response.getBody());
        log.info("hunyuan translate result: {} -> {}, {}", destLangText, translatedText, response.getStatusCode());

        return translatedText;
    }

    /**
     * Short translations such as "Amen." legitimately repeat, so only longer ones count as leaked context.
     */
    private boolean containsContextTranslation(String translatedText, List<TranslationContextHolder.Entry> context) {
        if (StringUtils.isBlank(translatedText)) {
            return false;
        }

        return context.stream()
                .map(TranslationContextHolder.Entry::translation)
                .filter(t -> t != null && t.length() >= MIN_LEAK_CHECK_LENGTH)
                .anyMatch(translatedText::contains);
    }

    private String resolveLangName(String destLang) {
        if (StringUtils.isBlank(destLang)) {
            return destLang;
        }

        String langName = lookupLangName(destLang);
        if (StringUtils.isNotBlank(langName)) {
            return langName;
        }

        int splitIdx = destLang.indexOf('-');
        if (splitIdx > 0) {
            langName = lookupLangName(destLang.substring(0, splitIdx));
            if (StringUtils.isNotBlank(langName)) {
                return langName;
            }
        }

        return destLang;
    }

    private String lookupLangName(String lang) {
        String langName = hunyuanConfig.getLangMap().get(lang);
        if (StringUtils.isNotBlank(langName)) {
            return langName;
        }
        return langMapConfig.getTranMap().get(lang);
    }

    private String extractContent(ChatCompletionResp resp) {
        if (resp == null || resp.getChoices() == null || resp.getChoices().isEmpty()) {
            return null;
        }
        ChatCompletionResp.Choice choice = resp.getChoices().get(0);
        if (choice == null || choice.getMessage() == null) {
            return null;
        }
        return choice.getMessage().getContent();
    }

}
