package org.icc.broadcast.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Data
@Component
@ConfigurationProperties(prefix = "hunyuan.config")
@RefreshScope
public class HunyuanConfig {

    private String url = "http://180.129.87.143:30082/v1/chat/completions";
    private String model = "hunyuan-mt-7b";
    private Double temperature = 0.1;
    private Integer maxTokens = 512;
    private String systemPrompt = "Translate the following segment into {destLang}, without additional explanation.";

    /**
     * number of previous sentences sent along as context, 0 disables context
     */
    private Integer contextSize = 3;
    /**
     * context is dropped when the previous sentence is older than this, 0 never drops it
     */
    private Integer contextMaxGapSeconds = 60;
    /**
     * placeholders: {context}, {destLang}, {text}
     */
    private String contextPrompt = "The following are the previous sentences and their {destLang} translations, for reference only:\n"
            + "{context}\n\n"
            + "Translate only the following segment into {destLang}, without additional explanation. "
            + "Do not translate the previous sentences again.\n\n"
            + "{text}";

    /**
     * dest lang code -> English language name used in the system prompt, e.g. my-MM -> Burmese
     */
    private Map<String, String> langMap = new HashMap<>(Map.of(
            "my-MM", "Burmese",
            "my", "Burmese",
            "zh-CN", "Chinese",
            "zh", "Chinese",
            "en-US", "English",
            "en", "English"
    ));

}
