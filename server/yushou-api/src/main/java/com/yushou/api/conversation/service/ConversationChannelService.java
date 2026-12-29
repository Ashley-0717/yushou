package com.yushou.api.conversation.service;

import com.yushou.api.conversation.dto.ChannelBindingView;
import com.yushou.api.conversation.dto.ChannelInboundMessage;
import com.yushou.api.conversation.dto.ChannelInboundResult;
import com.yushou.api.framework.auth.UserPrincipal;

import java.util.Optional;

/**
 * 外部通道会话编排（C1a）：把通道入站消息映射到指定用户的御助手会话并触发 9.5。
 */
public interface ConversationChannelService {

    /**
     * 入站消息落库并触发回答（单事务）：
     * 去重预检 → 取/建绑定与会话（被删会话懒修复）→ 占位去重 → 9.5 sendAs。
     *
     * @param user    已由通道端口解析并校验过的在职用户主体
     * @param message 入站消息；externalChatId / externalMessageId / text 必填
     */
    ChannelInboundResult submitInbound(UserPrincipal user, ChannelInboundMessage message);

    /** 按会话反查绑定（回复监听器定位外部会话）；未绑定返回 empty */
    Optional<ChannelBindingView> findBinding(long tenantId, long conversationId);
}
