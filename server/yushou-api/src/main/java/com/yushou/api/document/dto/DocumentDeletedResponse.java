package com.yushou.api.document.dto;

/**
 * 8.4 重复删除已删除文档的幂等成功响应（HTTP 200）。
 */
public record DocumentDeletedResponse(String documentId, boolean deleted) {
}
