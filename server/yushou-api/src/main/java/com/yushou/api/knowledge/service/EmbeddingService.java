package com.yushou.api.knowledge.service;

import java.util.ArrayList;
import java.util.List;

/**
 * 知识库向量嵌入服务（B1）：按模型标识路由哈希/真实两路。
 *
 * <p>模型标识与向量严格一致：{@link #LOCAL_HASH_MODEL} 走本地确定性哈希（1024 维，L2 归一化），
 * {@code text-embedding-} 前缀走 DashScope 真实模型。维度固定 1024，
 * 与 document_chunk.embedding vector(1024) 及 HNSW 索引对齐，检索 SQL 的距离算子不改。</p>
 *
 * <p>无 API 密钥时 {@link #activeModelId()} 返回 {@link #LOCAL_HASH_MODEL}，全链路回落哈希，
 * 与 V1.0 行为完全一致。真实模型调用失败（重试耗尽）抛 BizException，禁止静默回落哈希
 * （静默回落会产生「真实查询向量 × 哈希切片」的跨模型余弦垃圾结果）。</p>
 */
public interface EmbeddingService {

    /** 本地哈希模型标识（无密钥降级 / 存量索引真值）。 */
    String LOCAL_HASH_MODEL = "local-hash-1.0";

    /** 当前活跃模型：api-key 非空 → 配置的真实模型，否则 LOCAL_HASH_MODEL。 */
    String activeModelId();

    /** 按指定模型生成 L2 归一化后的 1024 维向量。非法模型抛 BizException(PARAM_INVALID)。 */
    float[] embed(String text, String modelId);

    /**
     * 兼容旧调用点的单参嵌入：固定走哈希模型，保持 V1.0 行为（无论是否配置密钥）。
     * Task 3 全链路接线后调用方改为显式传 kb 活跃模型，此默认方法届时移除。
     */
    default float[] embed(String text) {
        return embed(text, LOCAL_HASH_MODEL);
    }

    /** 批量嵌入：默认循环 embed；真实模型实现覆写为批量 HTTP（单批 ≤batchSize）。 */
    default List<float[]> embedBatch(List<String> texts, String modelId) {
        List<float[]> result = new ArrayList<>(texts.size());
        for (String text : texts) {
            result.add(embed(text, modelId));
        }
        return result;
    }

    /** 转为 pgvector 字面量：[0.012345,-0.067890,...] */
    String toLiteral(float[] vector);
}