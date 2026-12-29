package com.yushou.api.knowledge.service;

import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;

/**
 * 知识库切片与向量化：
 *  - 输入为 document.parse_blocks（解析管道产物，JSONB 数组：{ text/content, pageNo/page, sectionPath, blockType/type }）；
 *  - 每块正文按约 600 字合并/切分，正文为空时退化为文档名切片，保证刚上传未解析的文档也能进入检索；
 *  - 向量由 EmbeddingService 按模型标识批量嵌入（1024 维），写入 document_chunk.embedding；
 *  - 重建索引时按新 index_version 写入、成功后原子切换并清理旧版本切片。
 */
public interface KbIndexService {

    /**
     * 为某一文档在指定知识库下生成切片并写入库（调用方负责创建关联与更新关联状态）。
     *
     * @param modelId 嵌入模型标识（B1）：须与知识库活跃索引模型一致；
     *                重建迁移时传任务目标模型。空值回落 local-hash-1.0。
     * @return 写入的切片数
     */
    int insertChunks(KnowledgeBase kb, Document doc, int indexVersion, String modelId);

    /** 兼容旧调用点：按知识库当前活跃模型嵌入。 */
    default int insertChunks(KnowledgeBase kb, Document doc, int indexVersion) {
        return insertChunks(kb, doc, indexVersion, kb.getEmbeddingModel());
    }

    /** 按当前 indexVersion 重算知识库的文档数与切片数 */
    int[] refreshCounters(KnowledgeBase kb);

    /** 文档级索引摘要（按所有知识库里的剩余切片数汇总） */
    void refreshDocumentSummary(KnowledgeBase kb, long documentId);
}
