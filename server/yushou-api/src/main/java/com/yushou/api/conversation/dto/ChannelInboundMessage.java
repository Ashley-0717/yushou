package com.yushou.api.conversation.dto;

/**
 * 通道入站消息（已完成验签、白名单、@ 校验与身份映射后的最小字段）。
 *
 * @param externalChatId    外部会话 ID（飞书 chat_id，oc_xxx）
 * @param chatType          外部会话类型（p2p / group）
 * @param externalMessageId 外部消息 ID（飞书 message_id，om_xxx），去重键
 * @param text              已去除 @ 占位符的纯文本（≤4000 字由入口端口先校验）
 */
public record ChannelInboundMessage(
        String externalChatId,
        String chatType,
        String externalMessageId,
        String text) {
}
