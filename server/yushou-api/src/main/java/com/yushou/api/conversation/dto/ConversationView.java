package com.yushou.api.conversation.dto;

import java.util.List;

/**
 * Conversation 对象（9.1~9.3）。
 */
public record ConversationView(
        String conversationId,
        String title,
        String primaryScene,
        int messageCount,
        String lastMessagePreview,
        String createdAt,
        String updatedAt,
        List<String> knowledgeBaseIds) {
}
