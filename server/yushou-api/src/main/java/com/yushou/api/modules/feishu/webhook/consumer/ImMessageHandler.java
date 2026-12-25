package com.yushou.api.modules.feishu.webhook.consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.FeishuProperties;
import com.yushou.api.modules.common.port.ConversationEntryPort;
import com.yushou.api.modules.common.port.ConversationEntryPort.ConversationMessage;
import com.yushou.api.modules.common.port.ConversationEntryPort.SubmitResult;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.port.UserDirectoryPort.UserIdentity;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendTextCommand;
import com.yushou.model.entity.WebhookEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 16.1 {@code im.message.receive_v1} 事件处理：机器人单聊/群 @ 消息 → 会话消息 → 9.5 编排入口。
 *
 * <p>处理链路：解析 sender/message → 忽略非用户消息 → 群聊校验授权群白名单与 @ 机器人 →
 * 提取文本（去掉 {@code @_user_n} 占位）→ {@link UserDirectoryPort#findByFeishuIdentity} 映射平台用户
 * （未开通回引导文本）→ 按用户+会话频控 → {@link ConversationEntryPort#submit} 投递。
 * 文本类消息的引导回复均带幂等键（{@code guide-<messageId>}），重复消费不重复发送。</p>
 *
 * <p>D1 止血守卫（协作单 YS-COOP-20261225-01）：若注入的 {@link ConversationEntryPort} 仍是开发桩
 * （B2 未交付真实实现），消息不投递、直接标 {@code IGNORED} 并记 WARN，避免桩返回
 * {@code accepted=true} 把消息误标 {@code PROCESSED} 造成静默吞消息。</p>
 */
@Component
public class ImMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(ImMessageHandler.class);

    private static final String SENDER_TYPE_USER = "user";
    private static final String CHAT_TYPE_GROUP = "group";
    private static final String MESSAGE_TYPE_TEXT = "text";
    private static final Pattern MENTION_PLACEHOLDER = Pattern.compile("@_user_\\d+");

    static final String NOT_PROVISIONED_TEXT =
            "你还未开通御助手账号，请联系管理员在御助手管理后台「成员开通」中为你开通。";
    static final String UNSUPPORTED_TEXT = "目前仅支持文本消息，请用文字描述你的需求。";
    static final String EMPTY_TEXT = "请告诉我你需要处理什么，例如：帮我整理今天的待办。";
    static final String RATE_LIMITED_TEXT = "消息太频繁，请稍后再试。";

    private final UserDirectoryPort userDirectoryPort;
    private final ConversationEntryPort conversationEntryPort;
    private final FeishuImPort feishuImPort;
    private final WebhookMessageRateLimiter rateLimiter;
    private final FeishuProperties feishuProperties;
    private final ObjectMapper objectMapper;
    /** D1：ConversationEntryPort 是否仍为开发桩（B2 真实实现就位后自动为 false）。 */
    private final boolean conversationEntryStub;

    public ImMessageHandler(UserDirectoryPort userDirectoryPort,
                            ConversationEntryPort conversationEntryPort,
                            FeishuImPort feishuImPort,
                            WebhookMessageRateLimiter rateLimiter,
                            FeishuProperties feishuProperties,
                            ObjectMapper objectMapper) {
        this.userDirectoryPort = userDirectoryPort;
        this.conversationEntryPort = conversationEntryPort;
        this.feishuImPort = feishuImPort;
        this.rateLimiter = rateLimiter;
        this.feishuProperties = feishuProperties;
        this.objectMapper = objectMapper;
        this.conversationEntryStub = isStubPort(conversationEntryPort);
        if (this.conversationEntryStub) {
            log.warn("ConversationEntryPort is dev stub ({}); IM messages will be marked IGNORED "
                    + "until B2 delivers the real implementation (D1)", conversationEntryPort.getClass().getName());
        }
    }

    /** 桩识别：B3PortStubAutoConfiguration 内的 Stub* Bean（含其 Mockito/CGLIB 派生类）。 */
    private static boolean isStubPort(ConversationEntryPort port) {
        if (port == null) {
            return true;
        }
        for (Class<?> clazz = port.getClass(); clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            String name = clazz.getName();
            if (name.contains("Stub") || name.contains("B3PortStubAutoConfiguration")) {
                return true;
            }
        }
        return false;
    }

    public WebhookHandleResult handle(WebhookEvent event, JsonNode root) {
        JsonNode eventNode = root.path("event");
        JsonNode sender = eventNode.path("sender");
        String senderType = sender.path("sender_type").asText("");
        if (!SENDER_TYPE_USER.equals(senderType)) {
            return WebhookHandleResult.ignored("non-user sender: " + senderType);
        }
        JsonNode senderId = sender.path("sender_id");
        String openId = senderId.path("open_id").asText("");
        String feishuUserId = senderId.path("user_id").asText("");

        JsonNode message = eventNode.path("message");
        String messageId = message.path("message_id").asText("");
        String messageType = message.path("message_type").asText("");
        String chatId = message.path("chat_id").asText("");
        String chatType = message.path("chat_type").asText("");
        if (!StringUtils.hasText(messageId) || !StringUtils.hasText(chatId) || !StringUtils.hasText(openId)) {
            return WebhookHandleResult.ignored("incomplete message payload");
        }

        if (CHAT_TYPE_GROUP.equals(chatType)) {
            if (!authorizedGroupIds().contains(chatId)) {
                return WebhookHandleResult.ignored("group not authorized");
            }
            if (!mentionsBot(message)) {
                return WebhookHandleResult.ignored("group message without @bot");
            }
        }

        if (!MESSAGE_TYPE_TEXT.equals(messageType)) {
            sendTextQuietly(openId, UNSUPPORTED_TEXT, "guide-unsupported-" + messageId);
            return WebhookHandleResult.processed("guidance: unsupported message type " + messageType);
        }
        String text = extractText(message.path("content").asText(""));
        if (!StringUtils.hasText(text)) {
            sendTextQuietly(openId, EMPTY_TEXT, "guide-empty-" + messageId);
            return WebhookHandleResult.processed("guidance: empty text");
        }

        Optional<UserIdentity> identityOpt = userDirectoryPort.findByFeishuIdentity(openId, feishuUserId);
        if (identityOpt.isEmpty() || !StringUtils.hasText(identityOpt.get().userId())) {
            sendTextQuietly(openId, NOT_PROVISIONED_TEXT, "guide-unprovisioned-" + messageId);
            return WebhookHandleResult.processed("user not provisioned");
        }
        UserIdentity identity = identityOpt.get();
        event.setTenantId(parseLong(identity.tenantId()));

        if (conversationEntryStub) {
            log.warn("feishu IM message ignored: conversation entry is stub (D1 pending B2), "
                    + "messageId={}, openId={}", messageId, maskOpenId(openId));
            return WebhookHandleResult.ignored("conversation entry port is stub (D1 pending B2), message not persisted");
        }

        if (!rateLimiter.tryAcquire(identity.tenantId(), identity.userId(), chatId)) {
            sendTextQuietly(openId, RATE_LIMITED_TEXT, "guide-ratelimit-" + messageId);
            return WebhookHandleResult.ignored("rate limited");
        }

        SubmitResult submitted = conversationEntryPort.submit(new ConversationMessage(
                identity.tenantId(), identity.userId(), chatId, chatType, messageId, messageType, text));
        if (submitted != null && !submitted.accepted()) {
            return WebhookHandleResult.ignored("conversation entry rejected message");
        }
        return WebhookHandleResult.processed("submitted to conversation entry");
    }

    /** 群聊 @ 机器人判定：配置了 botOpenId 时要求 mentions 命中该 open_id；未配置时存在 mention 即视为 @ 机器人。 */
    private boolean mentionsBot(JsonNode message) {
        JsonNode mentions = message.path("mentions");
        if (!mentions.isArray() || mentions.isEmpty()) {
            return false;
        }
        String botOpenId = feishuProperties.getBotOpenId();
        if (!StringUtils.hasText(botOpenId)) {
            return true;
        }
        for (JsonNode mention : mentions) {
            if (botOpenId.trim().equals(mention.path("id").path("open_id").asText(""))) {
                return true;
            }
        }
        return false;
    }

    private Set<String> authorizedGroupIds() {
        Set<String> result = new LinkedHashSet<>();
        String raw = feishuProperties.getAuthorizedGroupIds();
        if (!StringUtils.hasText(raw)) {
            return result;
        }
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    /** 解析飞书 text 消息 content（JSON 字符串 {@code {"text":"..."}}）并去掉 @ 占位符。 */
    private String extractText(String content) {
        if (!StringUtils.hasText(content)) {
            return "";
        }
        try {
            JsonNode node = objectMapper.readTree(content);
            String text = node.path("text").asText("");
            return MENTION_PLACEHOLDER.matcher(text).replaceAll(" ").trim();
        } catch (Exception e) {
            log.debug("feishu message content is not json, fallback to raw text");
            return MENTION_PLACEHOLDER.matcher(content).replaceAll(" ").trim();
        }
    }

    private void sendTextQuietly(String openId, String text, String idempotencyKey) {
        try {
            feishuImPort.sendText(new SendTextCommand("open_id", openId, text, idempotencyKey));
        } catch (RuntimeException e) {
            log.warn("feishu im reply failed: openId={}, key={}, error={}",
                    maskOpenId(openId), idempotencyKey, e.getClass().getSimpleName());
        }
    }

    private static String maskOpenId(String openId) {
        if (openId == null || openId.length() <= 8) {
            return "***";
        }
        return openId.substring(0, 6) + "***";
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
