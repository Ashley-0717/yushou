package com.yushou.api.conversation.channel;

import com.yushou.api.conversation.dto.ChannelInboundMessage;
import com.yushou.api.conversation.dto.ChannelInboundResult;
import com.yushou.api.conversation.service.ConversationChannelService;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.ConversationEntryPort;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendTextCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Optional;

/**
 * 16.1 → 9.5 真实会话入口（C1a）：替换 B3 开发桩。
 *
 * <p>桩 {@code B3PortStubAutoConfiguration.StubConversationEntryPort} 带
 * {@code @ConditionalOnMissingBean(ConversationEntryPort.class)}，本 {@code @Component} 注册后自动退让；
 * {@code ImMessageHandler} 的 D1 守卫按类名是否含 {@code Stub} 判定，本类名不含，守卫自动解除。</p>
 *
 * <p>职责边界：把飞书身份解析为平台在职用户主体（{@link UserPrincipalFactory}）→ 文本长度与账号状态前置校验
 * （不合格回引导文本并 mark PROCESSED，不重试）→ 交给 {@link ConversationChannelService#submitInbound}。
 * 业务异常不在此吞咽，交还 webhook 消费层按既有重试策略处理；重复消息与引导消息返回 accepted=true（不再重试）。</p>
 */
@Component
public class RealConversationEntryPort implements ConversationEntryPort {

    private static final Logger log = LoggerFactory.getLogger(RealConversationEntryPort.class);

    private static final int MAX_TEXT_CHARS = 4000;
    static final String INACTIVE_TEXT = "你的御助手账号当前不可用（未开通、已停用或已离职），请联系管理员处理。";
    static final String TOO_LONG_TEXT = "消息过长（最多 4000 字），请精简后再发送。";

    private final UserPrincipalFactory principalFactory;
    private final ConversationChannelService channelService;
    private final FeishuImPort feishuImPort;

    public RealConversationEntryPort(UserPrincipalFactory principalFactory,
                                     ConversationChannelService channelService,
                                     FeishuImPort feishuImPort) {
        this.principalFactory = principalFactory;
        this.channelService = channelService;
        this.feishuImPort = feishuImPort;
    }

    @Override
    public SubmitResult submit(ConversationMessage message) {
        if (message == null) {
            return new SubmitResult("", false);
        }
        Long tenantId = parseLong(message.tenantId());
        Long userId = parseLong(message.userId());
        String messageId = trimToEmpty(message.messageId());
        if (tenantId == null || userId == null || !StringUtils.hasText(message.chatId()) || messageId.isEmpty()) {
            log.warn("conversation entry rejected incomplete message: tenantIdPresent={}, userIdPresent={}, messageIdPresent={}",
                    tenantId != null, userId != null, !messageId.isEmpty());
            return new SubmitResult("", false);
        }
        String text = message.text() == null ? "" : message.text().trim();
        if (text.isEmpty()) {
            return new SubmitResult("", true);
        }
        Optional<UserPrincipal> principalOpt = principalFactory.findActive(tenantId, userId);
        if (principalOpt.isEmpty()) {
            log.warn("feishu inbound ignored: user not active, tenantId={}, userId={}, messageId={}",
                    tenantId, userId, messageId);
            sendGuide(message.chatId(), INACTIVE_TEXT, "guide-inactive-" + messageId);
            return new SubmitResult("", true);
        }
        if (text.length() > MAX_TEXT_CHARS) {
            sendGuide(message.chatId(), TOO_LONG_TEXT, "guide-toolong-" + messageId);
            return new SubmitResult("", true);
        }
        ChannelInboundResult result = channelService.submitInbound(principalOpt.get(),
                new ChannelInboundMessage(message.chatId(), trimToEmpty(message.chatType()), messageId, text));
        if (result.duplicate()) {
            log.info("feishu inbound duplicate ignored: messageId={}, conversationId={}",
                    messageId, result.conversationId());
        }
        return new SubmitResult(result.conversationId(), true);
    }

    /** 引导文本发到 chat_id；发送失败只记 WARN（用户重发消息即可再触发） */
    private void sendGuide(String chatId, String text, String idempotencyKey) {
        try {
            feishuImPort.sendText(new SendTextCommand("chat_id", chatId, text, idempotencyKey));
        } catch (RuntimeException e) {
            log.warn("feishu guide reply failed: key={}, error={}", idempotencyKey, e.getClass().getSimpleName());
        }
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static Long parseLong(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
