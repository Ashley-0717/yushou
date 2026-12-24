package com.yushou.api.document.dto;

import java.util.List;
import java.util.Map;

/**
 * Document 对象（8.1/8.3 完整出参；列表项使用 {@link DocumentSummaryView} 字段子集）。
 */
public record DocumentView(
        String documentId,
        String name,
        String fileId,
        String fileType,
        long sizeBytes,
        String sensitivityLevel,
        String parseStatus,
        Map<String, Object> parseError,
        String indexStatus,
        int chunkCount,
        int pageCount,
        List<String> kbIds,
        String ownerId,
        String ownerName,
        int version,
        String createdAt,
        String updatedAt,
        String parseTaskId) {
}
