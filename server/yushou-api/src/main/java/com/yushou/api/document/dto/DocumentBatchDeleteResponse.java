package com.yushou.api.document.dto;

import java.util.List;

/**
 * 8.4 批量删除文档响应（HTTP 202）：返回生成的确认单与纳入/跳过的文档 ID。
 * skippedDocumentIds 包含不存在、无权限、已删除或已在待确认删除单中的文档。
 */
public record DocumentBatchDeleteResponse(
        String confirmationId,
        String status,
        String expiresAt,
        List<String> documentIds,
        List<String> skippedDocumentIds) {
}
