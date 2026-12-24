package com.yushou.api.document.dto;

/**
 * 8.4 删除文档受理响应（HTTP 202）：创建 DOCUMENT_DELETE 确认单，待人工确认后执行删除。
 */
public record DocumentDeleteAcceptedResponse(String confirmationId, String status, String expiresAt) {
}
