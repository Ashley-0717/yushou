package com.yushou.api.conversation.event;

import java.util.List;
import java.util.Map;

/**
 * 问答终态领域事件：唯一发布方 {@code ConversationMessageServiceImpl.runAnswer}；
 * status 取值 COMPLETED / FAILED（CANCELLED 不发布）。LISTENER 需自行防御字段缺失。
 */
public record ConversationAnswerFinishedEvent(
        long tenantId,
        long userId,
        long conversationId,
        long assistantMessageId,
        String status,
        String content,
        List<Map<String, Object>> citations,
        String finishReason,
        String userTip,
        String traceId) {
}
