package com.yushou.api.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Qwen 模型网关配置（DashScope OpenAI 兼容模式）。
 * 所有外部可调参数均支持环境变量注入，API Key 不得写入日志或响应。
 */
@Data
@Component
@ConfigurationProperties(prefix = "yushou.qwen")
public class QwenProperties {

    /** DashScope API Key（只读注入，禁止打印） */
    private String apiKey;

    /** OpenAI 兼容模式 base url（末尾有无斜杠均可） */
    private String baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1";

    /** 主模型 */
    private String model = "qwen-plus";

    /** 备用模型；为空表示不启用模型级故障切换 */
    private String fallbackModel = "";

    /** 单次请求超时（秒） */
    private int timeoutSeconds = 120;

    /** 连接建立超时（秒） */
    private int connectTimeoutSeconds = 10;

    /** 可重试失败（429/5xx/网络异常）的最大重试次数，不含首次请求 */
    private int maxRetries = 2;

    /** 重试基础退避（毫秒），按指数增长并加少量抖动 */
    private long retryBackoffMillis = 500;

    /** 采样温度；为空时使用供应商默认值 */
    private Double temperature;

    /** 最大输出 token 数；为空或 <=0 时使用供应商默认值 */
    private Integer maxTokens;

    /** 熔断阈值：同一模型连续失败达到该次数后熔断；<=0 表示关闭熔断 */
    private int circuitBreakerFailureThreshold = 5;

    /** 熔断保持时间（秒） */
    private int circuitBreakerOpenSeconds = 30;
}
