package com.yushou.api.conversation.dto;

import java.util.List;
import java.util.Map;

/**
 * Message 对象（9.6 会话消息列表）。
 */
public record MessageView(
        String messageId,
        String conversationId,
        String role,
        String status,
        String content,
        String taskId,
        List<Map<String, Object>> citations,
        List<Map<String, Object>> attachments,
        Map<String, Object> feedback,
        String finishReason,
        Map<String, Object> error,
        long elapsedMs,
        String createdAt) {
}
