package com.yushou.api.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "yushou.qwen")
public class QwenProperties {

    /** DashScope API Key */
    private String apiKey;

    /** OpenAI 兼容模式 base url */
    private String baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1";

    /** 聊天模型 */
    private String model = "qwen-plus";

    /** 单次请求超时（秒） */
    private int timeoutSeconds = 120;
}
