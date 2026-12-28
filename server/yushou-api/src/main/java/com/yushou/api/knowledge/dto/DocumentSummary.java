package com.yushou.api.knowledge.dto;

/**
 * 7.6 知识库内文档列表项（DocumentSummary）。
 */
public record DocumentSummary(
        String documentId,
        String name,
        String fileId,
        String fileType,
        long sizeBytes,
        String sensitivityLevel,
        String parseStatus,
        String indexStatus,
        int chunkCount,
        String updatedAt,
        String createdAt) {
}
