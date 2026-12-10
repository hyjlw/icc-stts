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

    @Getter
    private String provider = "hunyuan";

    private final HunyuanConfig hunyuanConfig;
    private final LangMapConfig langMapConfig;
    private final RestTemplate restTemplate;

    public SpeechResult translateText(String srcLang, String destLang, String text) {
        log.info("start to hunyuan translate: {}->{}, {}", srcLang, destLang, text);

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
            String systemPrompt = hunyuanConfig.getSystemPrompt().replace("{destLang}", destLangText);

            ChatCompletionReq req = ChatCompletionReq.builder()
                    .model(hunyuanConfig.getModel())
                    .messages(List.of(
                            ChatMessage.builder().role("system").content(systemPrompt).build(),
                            ChatMessage.builder().role("user").content(text).build()
                    ))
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
