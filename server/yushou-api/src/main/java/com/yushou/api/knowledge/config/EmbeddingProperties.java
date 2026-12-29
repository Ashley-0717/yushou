package com.yushou.api.knowledge.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 知识库真实向量嵌入配置（B1）。API Key 复用 {@code yushou.qwen.api-key}，不在此重复配置。
 * 所有参数支持环境变量注入（application.yml 中 EMBEDDING_* 占位）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "yushou.embedding")
public class EmbeddingProperties {

    /** 真实嵌入模型（DashScope OpenAI 兼容模式 /embeddings） */
    private String model = "text-embedding-v4";

    /** 单请求批量上限（DashScope text-embedding-v4 上限 10 条） */
    private int batchSize = 10;

    /** 单次请求超时（秒） */
    private int timeoutSeconds = 30;

    /** 可重试失败（429/5xx/网络异常）的最大重试次数，不含首次请求 */
    private int maxRetries = 2;

    /** 重试基础退避（毫秒），按指数增长 */
    private long retryBackoffMillis = 500;
}