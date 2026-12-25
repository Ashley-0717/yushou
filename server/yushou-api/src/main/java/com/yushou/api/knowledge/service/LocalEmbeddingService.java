package com.yushou.api.knowledge.service;

/**
 * 本地确定性向量生成（V1.0 默认实现）：
 *  - 维度 1024，与 document_chunk.embedding vector(1024) 对齐；
 *  - 中文按连续汉字的 2-gram、英文/数字按词切分，用带符号特征哈希累加到维度，再 L2 归一化；
 *  - 文本重叠越多余弦相似度越高，可在未接入真实向量模型（text-embedding-v4）时让 RAG 链路跑通。
 * 接入真实向量模型后，用同一维度的模型输出替换本实现即可（检索 SQL 无需改动）。
 */
public interface LocalEmbeddingService {

    /** 生成 L2 归一化后的 1024 维向量 */
    float[] embed(String text);

    /** 转为 pgvector 字面量：[0.012345,-0.067890,...] */
    String toLiteral(float[] vector);
}
