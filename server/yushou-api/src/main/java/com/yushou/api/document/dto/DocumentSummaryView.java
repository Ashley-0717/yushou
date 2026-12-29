package com.yushou.api.document.dto;

import java.util.List;

/**
 * 8.2 我的文档列表项（DocumentSummary：Document 的字段子集）。
 */
public record DocumentSummaryView(
        String documentId,
        String name,
        String fileId,
        String fileType,
        long sizeBytes,
        String sensitivityLevel,
        String parseStatus,
        String indexStatus,
        int chunkCount,
        int pageCount,
        List<String> kbIds,
        String ownerId,
        String ownerName,
        int version,
        String createdAt,
        String updatedAt,
        boolean hasSummary,
        boolean summaryGenerating,
        boolean deletePending) {
}
