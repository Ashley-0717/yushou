package com.yushou.api.conversation.dto;

/**
 * 通道绑定视图（内部使用，不对外暴露 HTTP 接口）。
 */
public record ChannelBindingView(
        long conversationId,
        long userId,
        String channel,
        String externalChatId,
        String chatType) {
}
