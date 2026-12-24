package com.yushou.api.knowledge.dto;

/**
 * 7.8 从知识库移除文档响应。
 */
public record RemoveDocumentResponse(String documentId, String indexStatus) {
}
