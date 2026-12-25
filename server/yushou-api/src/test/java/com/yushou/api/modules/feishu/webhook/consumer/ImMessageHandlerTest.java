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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 16.1 im.message.receive_v1 处理器单测：单聊投递、未开通引导、群聊授权与 @ 机器人、频控、非文本/空文本引导、幂等键。
 */
class ImMessageHandlerTest {

    private UserDirectoryPort userDirectoryPort;
    private ConversationEntryPort conversationEntryPort;
    private FeishuImPort feishuImPort;
    private WebhookMessageRateLimiter rateLimiter;
    private FeishuProperties properties;
    private ObjectMapper objectMapper;
    private ImMessageHandler handler;

    @BeforeEach
    void setUp() {
        userDirectoryPort = mock(UserDirectoryPort.class);
        conversationEntryPort = mock(ConversationEntryPort.class);
        feishuImPort = mock(FeishuImPort.class);
        rateLimiter = mock(WebhookMessageRateLimiter.class);
        properties = new FeishuProperties();
        objectMapper = new ObjectMapper();
        handler = new ImMessageHandler(userDirectoryPort, conversationEntryPort, feishuImPort,
                rateLimiter, properties, objectMapper);
        when(rateLimiter.tryAcquire(anyString(), anyString(), anyString())).thenReturn(true);
    }

    private WebhookEvent event(String eventId) {
        WebhookEvent event = new WebhookEvent();
        event.setId(9001L);
        event.setEventId(eventId);
        event.setEventType("im.message.receive_v1");
        return event;
    }

    private JsonNode p2pText(String contentJson, String messageType) {
        try {
            return objectMapper.readTree("""
                    {"schema":"2.0","header":{"event_id":"fc_1","event_type":"im.message.receive_v1"},
                     "event":{"sender":{"sender_id":{"open_id":"ou_user","user_id":"u_user"},"sender_type":"user"},
                     "message":{"message_id":"om_1","message_type":"%s","content":%s,
                     "chat_id":"oc_chat","chat_type":"p2p"}}}
                    """.formatted(messageType, objectMapper.writeValueAsString(contentJson)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode groupMessage(String chatId, String mentionsJson) {
        try {
            return objectMapper.readTree("""
                    {"schema":"2.0","header":{"event_id":"fc_g","event_type":"im.message.receive_v1"},
                     "event":{"sender":{"sender_id":{"open_id":"ou_user","user_id":"u_user"},"sender_type":"user"},
                     "message":{"message_id":"om_g","message_type":"text",
                     "content":"{\\"text\\":\\"@_user_1 帮我整理待办\\"}",
                     "chat_id":"%s","chat_type":"group","mentions":%s}}}
                    """.formatted(chatId, mentionsJson));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void p2pTextMessageIsMappedAndSubmittedToConversationEntry() {
        WebhookEvent event = event("fc_1");
        when(userDirectoryPort.findByFeishuIdentity("ou_user", "u_user"))
                .thenReturn(Optional.of(new UserIdentity("200", "100", "张三", "zs@example.com")));
        when(conversationEntryPort.submit(any())).thenReturn(new SubmitResult("c_1", true));

        WebhookHandleResult result = handler.handle(event, p2pText("{\"text\":\"@_user_1 帮我整理一下今天的待办\"}", "text"));

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        assertThat(event.getTenantId()).isEqualTo(100L);
        ArgumentCaptor<ConversationMessage> captor = ArgumentCaptor.forClass(ConversationMessage.class);
        verify(conversationEntryPort).submit(captor.capture());
        ConversationMessage message = captor.getValue();
        assertThat(message.tenantId()).isEqualTo("100");
        assertThat(message.userId()).isEqualTo("200");
        assertThat(message.chatId()).isEqualTo("oc_chat");
        assertThat(message.chatType()).isEqualTo("p2p");
        assertThat(message.messageId()).isEqualTo("om_1");
        assertThat(message.messageType()).isEqualTo("text");
        assertThat(message.text()).isEqualTo("帮我整理一下今天的待办");
        verify(feishuImPort, never()).sendText(any());
    }

    @Test
    void unprovisionedUserReceivesGuidanceTextWithIdempotencyKey() {
        WebhookEvent event = event("fc_2");
        when(userDirectoryPort.findByFeishuIdentity("ou_user", "u_user")).thenReturn(Optional.empty());

        WebhookHandleResult result = handler.handle(event, p2pText("{\"text\":\"你好\"}", "text"));

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        ArgumentCaptor<SendTextCommand> captor = ArgumentCaptor.forClass(SendTextCommand.class);
        verify(feishuImPort).sendText(captor.capture());
        assertThat(captor.getValue().receiveIdType()).isEqualTo("open_id");
        assertThat(captor.getValue().receiveId()).isEqualTo("ou_user");
        assertThat(captor.getValue().text()).isEqualTo(ImMessageHandler.NOT_PROVISIONED_TEXT);
        assertThat(captor.getValue().idempotencyKey()).isEqualTo("guide-unprovisioned-om_1");
        verifyNoInteractions(conversationEntryPort);
    }

    @Test
    void groupMessageRequiresAuthorizedChatAndBotMention() {
        properties.setAuthorizedGroupIds("oc_ok, oc_ok2");
        WebhookEvent event = event("fc_g");

        WebhookHandleResult unauthorized = handler.handle(event, groupMessage("oc_other", "[{\"id\":{\"open_id\":\"ou_bot\"}}]"));
        assertThat(unauthorized.status().name()).isEqualTo("IGNORED");
        assertThat(unauthorized.detail()).contains("group not authorized");

        WebhookHandleResult noMention = handler.handle(event, groupMessage("oc_ok", "[]"));
        assertThat(noMention.status().name()).isEqualTo("IGNORED");
        assertThat(noMention.detail()).contains("@bot");
        verifyNoInteractions(userDirectoryPort, conversationEntryPort);

        when(userDirectoryPort.findByFeishuIdentity("ou_user", "u_user"))
                .thenReturn(Optional.of(new UserIdentity("200", "100", "张三", "")));
        when(conversationEntryPort.submit(any())).thenReturn(new SubmitResult("c_2", true));
        WebhookHandleResult accepted = handler.handle(event, groupMessage("oc_ok", "[{\"id\":{\"open_id\":\"ou_bot\"}}]"));
        assertThat(accepted.status().name()).isEqualTo("PROCESSED");
        verify(conversationEntryPort).submit(any());
    }

    @Test
    void groupMentionMustMatchConfiguredBotOpenId() {
        properties.setAuthorizedGroupIds("oc_ok");
        properties.setBotOpenId("ou_bot_real");

        WebhookHandleResult result = handler.handle(event("fc_g2"),
                groupMessage("oc_ok", "[{\"id\":{\"open_id\":\"ou_other\"}}]"));

        assertThat(result.status().name()).isEqualTo("IGNORED");
        verifyNoInteractions(conversationEntryPort);
    }

    @Test
    void rateLimitedMessageIsIgnoredAndRepliesWithRetryText() {
        WebhookEvent event = event("fc_3");
        when(userDirectoryPort.findByFeishuIdentity("ou_user", "u_user"))
                .thenReturn(Optional.of(new UserIdentity("200", "100", "张三", "")));
        when(rateLimiter.tryAcquire("100", "200", "oc_chat")).thenReturn(false);

        WebhookHandleResult result = handler.handle(event, p2pText("{\"text\":\"在吗\"}", "text"));

        assertThat(result.status().name()).isEqualTo("IGNORED");
        assertThat(result.detail()).contains("rate limited");
        ArgumentCaptor<SendTextCommand> captor = ArgumentCaptor.forClass(SendTextCommand.class);
        verify(feishuImPort).sendText(captor.capture());
        assertThat(captor.getValue().text()).isEqualTo(ImMessageHandler.RATE_LIMITED_TEXT);
        assertThat(captor.getValue().idempotencyKey()).isEqualTo("guide-ratelimit-om_1");
        verifyNoInteractions(conversationEntryPort);
    }

    @Test
    void unsupportedMessageTypeAndEmptyTextReceiveGuidance() {
        WebhookHandleResult unsupported = handler.handle(event("fc_4"), p2pText("{\"image_key\":\"img\"}", "image"));
        assertThat(unsupported.status().name()).isEqualTo("PROCESSED");
        assertThat(unsupported.detail()).contains("unsupported message type");

        WebhookHandleResult empty = handler.handle(event("fc_5"), p2pText("{\"text\":\"@_user_1  \"}", "text"));
        assertThat(empty.status().name()).isEqualTo("PROCESSED");
        assertThat(empty.detail()).contains("empty text");

        ArgumentCaptor<SendTextCommand> captor = ArgumentCaptor.forClass(SendTextCommand.class);
        verify(feishuImPort, org.mockito.Mockito.times(2)).sendText(captor.capture());
        assertThat(captor.getAllValues()).extracting(SendTextCommand::text)
                .containsExactly(ImMessageHandler.UNSUPPORTED_TEXT, ImMessageHandler.EMPTY_TEXT);
        verifyNoInteractions(conversationEntryPort);
    }

    @Test
    void nonUserSenderIsIgnored() {
        try {
            JsonNode root = objectMapper.readTree("""
                    {"schema":"2.0","header":{"event_id":"fc_6","event_type":"im.message.receive_v1"},
                     "event":{"sender":{"sender_id":{"open_id":"ou_bot"},"sender_type":"app"},
                     "message":{"message_id":"om_6","message_type":"text","content":"{\\"text\\":\\"hi\\"}",
                     "chat_id":"oc_chat","chat_type":"p2p"}}}
                    """);
            WebhookHandleResult result = handler.handle(event("fc_6"), root);
            assertThat(result.status().name()).isEqualTo("IGNORED");
            assertThat(result.detail()).contains("non-user sender");
            verifyNoInteractions(userDirectoryPort, conversationEntryPort);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void rejectedByConversationEntryIsIgnored() {
        when(userDirectoryPort.findByFeishuIdentity("ou_user", "u_user"))
                .thenReturn(Optional.of(new UserIdentity("200", "100", "张三", "")));
        when(conversationEntryPort.submit(any())).thenReturn(new SubmitResult("c_1", false));

        WebhookHandleResult result = handler.handle(event("fc_7"), p2pText("{\"text\":\"你好\"}", "text"));

        assertThat(result.status().name()).isEqualTo("IGNORED");
        assertThat(result.detail()).contains("rejected");
    }

    @Test
    void replyFailureDoesNotBreakGuidancePath() {
        when(userDirectoryPort.findByFeishuIdentity("ou_user", "u_user")).thenReturn(Optional.empty());
        when(feishuImPort.sendText(any())).thenThrow(new RuntimeException("feishu down"));

        WebhookHandleResult result = handler.handle(event("fc_8"), p2pText("{\"text\":\"你好\"}", "text"));

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        verify(conversationEntryPort, never()).submit(any());
    }

    /** 模拟 B3PortStubAutoConfiguration.StubConversationEntryPort：类名含 Stub，触发 D1 守卫。 */
    static class StubConversationEntryPort implements ConversationEntryPort {
        @Override
        public SubmitResult submit(ConversationMessage message) {
            return new SubmitResult("stub-conversation-1", true);
        }
    }

    /** 模拟 B2 交付的真实实现：类名不含 Stub，不触发守卫。 */
    static class RealConversationEntryPort implements ConversationEntryPort {
        @Override
        public SubmitResult submit(ConversationMessage message) {
            return new SubmitResult("c_real", true);
        }
    }

    @Test
    void stubConversationEntryMarksIgnoredWithoutSubmitOrRateLimit() {
        ConversationEntryPort stubPort = mock(StubConversationEntryPort.class);
        handler = new ImMessageHandler(userDirectoryPort, stubPort, feishuImPort,
                rateLimiter, properties, objectMapper);
        when(userDirectoryPort.findByFeishuIdentity("ou_user", "u_user"))
                .thenReturn(Optional.of(new UserIdentity("200", "100", "张三", "")));

        WebhookHandleResult result = handler.handle(event("fc_stub"), p2pText("{\"text\":\"帮我整理待办\"}", "text"));

        assertThat(result.status().name()).isEqualTo("IGNORED");
        assertThat(result.detail()).contains("stub");
        verifyNoInteractions(stubPort);
        verify(rateLimiter, never()).tryAcquire(anyString(), anyString(), anyString());
        verify(feishuImPort, never()).sendText(any());
    }

    @Test
    void stubPortDoesNotBlockUnprovisionedGuidance() {
        ConversationEntryPort stubPort = mock(StubConversationEntryPort.class);
        handler = new ImMessageHandler(userDirectoryPort, stubPort, feishuImPort,
                rateLimiter, properties, objectMapper);
        when(userDirectoryPort.findByFeishuIdentity("ou_user", "u_user")).thenReturn(Optional.empty());

        WebhookHandleResult result = handler.handle(event("fc_stub2"), p2pText("{\"text\":\"你好\"}", "text"));

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        verify(feishuImPort).sendText(any());
        verifyNoInteractions(stubPort);
    }

    @Test
    void realConversationEntryBeanIsNotTreatedAsStub() {
        ConversationEntryPort realPort = mock(RealConversationEntryPort.class);
        handler = new ImMessageHandler(userDirectoryPort, realPort, feishuImPort,
                rateLimiter, properties, objectMapper);
        when(userDirectoryPort.findByFeishuIdentity("ou_user", "u_user"))
                .thenReturn(Optional.of(new UserIdentity("200", "100", "张三", "")));
        when(realPort.submit(any())).thenReturn(new SubmitResult("c_real", true));

        WebhookHandleResult result = handler.handle(event("fc_real"), p2pText("{\"text\":\"帮我整理待办\"}", "text"));

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        verify(realPort).submit(any());
    }
}
