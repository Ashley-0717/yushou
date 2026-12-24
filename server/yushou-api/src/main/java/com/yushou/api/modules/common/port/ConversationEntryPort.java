package com.yushou.api.modules.common.port;

/**
 * 会话编排入口（B2，9.5）端口：16.1 消费飞书私聊/群 @ 消息后，交给该入口创建/复用会话并触发编排。
 */
public interface ConversationEntryPort {

    /** 投递一条入站消息（幂等由调用方按 messageId/eventId 保证）。 */
    SubmitResult submit(ConversationMessage message);

    /**
     * @param chatId    飞书会话 ID（oc_xxx）
     * @param chatType  p2p / group
     * @param messageId 飞书消息 ID（om_xxx）
     */
    record ConversationMessage(String tenantId, String userId, String chatId, String chatType,
                               String messageId, String messageType, String text) {
    }

    record SubmitResult(String conversationId, boolean accepted) {
    }
}
