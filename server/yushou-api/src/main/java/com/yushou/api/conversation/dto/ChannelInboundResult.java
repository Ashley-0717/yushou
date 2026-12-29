package com.yushou.api.conversation.dto;

/**
 * 通道入站处理结果。
 *
 * @param conversationId 本次（或首次）落入的会话 ID；重复消息时为首次落入的会话 ID（可能为 ""）
 * @param duplicate      true 表示同外部消息 ID 已处理过，本次未落库未回答
 */
public record ChannelInboundResult(String conversationId, boolean duplicate) {
}
