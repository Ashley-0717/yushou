package com.yushou.api.knowledge.dto;

/**
 * 7.5 删除知识库响应：删除立即生效，传播任务异步完成。
 */
public record DeleteKnowledgeBaseResponse(String kbId, boolean deleted, String propagationTaskId) {
}
