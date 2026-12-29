package com.yushou.api.knowledge.dto;

/**
 * 7.9 重建索引请求体。
 *
 * @param reason         重建原因（≤200 字，可空）
 * @param embeddingModel B1：目标嵌入模型（可选）。显式值须为 local-hash-1.0 或 text-embedding-* 前缀；
 *                       未传时：配置了 API Key → 全局活跃模型，否则沿用知识库当前模型。
 */
public record ReindexRequest(String reason, String embeddingModel) {

    /** 兼容旧调用点：不指定目标模型。 */
    public ReindexRequest(String reason) {
        this(reason, null);
    }
}