package com.yushou.api.knowledge.dto;

/**
 * 7.10 检索结果切片：含引用元数据（文档名/页码/章节路径/生效日期/敏感级）。
 */
public record SearchChunk(
        String chunkId,
        String documentId,
        String documentName,
        int pageNo,
        String sectionPath,
        String content,
        String score,
        String effectiveDate,
        String sensitivityLevel,
        String updatedAt) {
}
