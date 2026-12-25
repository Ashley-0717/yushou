package com.yushou.api.modules.feishu.webhook;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.FeishuProperties;
import com.yushou.api.modules.feishu.webhook.consumer.CardActionHandler;
import com.yushou.api.modules.feishu.webhook.consumer.CardActionResult;
import com.yushou.api.modules.feishu.webhook.service.impl.FeishuWebhookServiceImpl;
import com.yushou.mapper.WebhookEventMapper;
import com.yushou.model.entity.WebhookEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 16.1 回调服务单测：验签失败、时间戳超窗、url_verification（明文/加密）、event_id 去重（Redis 与 DB 唯一索引）、
 * 未知事件 200 与入队字段、解密失败、落库/入队异常处理、密钥缺失 fail-closed。
 */
class FeishuWebhookServiceTest {

    private static final String ENCRYPT_KEY = "test-encrypt-key-0123456789";
    private static final String VERIFICATION_TOKEN = "test-verification-token";

    private FeishuProperties properties;
    private WebhookEventMapper mapper;
    private FeishuWebhookDeduplicator deduplicator;
    private FeishuWebhookQueue queue;
    private CardActionHandler cardActionHandler;
    private FeishuWebhookServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new FeishuProperties();
        properties.setEncryptKey(ENCRYPT_KEY);
        properties.setVerificationToken(VERIFICATION_TOKEN);
        mapper = mock(WebhookEventMapper.class);
        deduplicator = mock(FeishuWebhookDeduplicator.class);
        queue = mock(FeishuWebhookQueue.class);
        cardActionHandler = mock(CardActionHandler.class);
        service = new FeishuWebhookServiceImpl(properties, new FeishuWebhookCrypto(properties),
                mapper, deduplicator, queue, cardActionHandler, new ObjectMapper());
    }

    private static String sign(String timestamp, String nonce, String key, String body) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((timestamp + nonce + key + body).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encrypt(String key, String plaintext) {
        try {
            byte[] keyBytes = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            byte[] iv = new byte[16];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv));
            byte[] enc = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + enc.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(enc, 0, combined, iv.length, enc.length);
            return Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private FeishuWebhookResult callWithValidSignature(String body) {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = "nonce-1";
        String sig = sign(ts, nonce, ENCRYPT_KEY, body);
        return service.handle(ts, nonce, sig, body);
    }

    private static String eventEnvelope(String eventId, String eventType) {
        return """
                {"schema":"2.0","header":{"event_id":"%s","event_type":"%s","create_time":"1766471340000",
                "tenant_key":"tenant_key_1","app_id":"cli_xxx"},
                "event":{"sender":{"sender_id":{"open_id":"ou_xxx","user_id":"u_xxx"},"sender_type":"user"},
                "message":{"message_id":"om_xxx","message_type":"text","content":"{\\"text\\":\\"hi\\"}",
                "chat_id":"oc_xxx","chat_type":"p2p"}}}
                """.formatted(eventId, eventType);
    }

    @Test
    void invalidSignatureIsRejectedWith401WithoutTouchingDbOrQueue() {
        String body = eventEnvelope("fc_evt_bad", "im.message.receive_v1");
        String ts = String.valueOf(Instant.now().getEpochSecond());

        FeishuWebhookResult result = service.handle(ts, "nonce-1", "deadbeef", body);

        assertThat(result.status().value()).isEqualTo(401);
        assertThat(result.body()).containsEntry("code", 401).containsEntry("msg", "invalid signature");
        verifyNoInteractions(mapper, queue, deduplicator);
    }

    @Test
    void expiredTimestampBeyond300sIsRejectedWith401() {
        String body = eventEnvelope("fc_evt_old", "im.message.receive_v1");
        String expiredTs = String.valueOf(Instant.now().getEpochSecond() - 301);
        String sig = sign(expiredTs, "nonce-1", ENCRYPT_KEY, body);

        FeishuWebhookResult result = service.handle(expiredTs, "nonce-1", sig, body);

        assertThat(result.status().value()).isEqualTo(401);
        assertThat(result.body()).containsEntry("msg", "invalid timestamp");
        verifyNoInteractions(mapper, queue, deduplicator);
    }

    @Test
    void missingSignatureHeadersAreRejectedWith401() {
        FeishuWebhookResult result = service.handle(null, null, null, "{}");

        assertThat(result.status().value()).isEqualTo(401);
        assertThat(result.body()).containsEntry("msg", "invalid timestamp");
        verifyNoInteractions(mapper, queue);
    }

    @Test
    void urlVerificationReturnsChallengeDirectlyWithoutEnvelopeOrPersistence() {
        String body = "{\"challenge\":\"3e8b1d\",\"token\":\"" + VERIFICATION_TOKEN
                + "\",\"type\":\"url_verification\"}";

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        assertThat(result.body()).containsOnlyKeys("challenge").containsEntry("challenge", "3e8b1d");
        verifyNoInteractions(mapper, queue, deduplicator);
    }

    @Test
    void encryptedUrlVerificationIsDecryptedAndReturnsChallenge() {
        String plaintext = "{\"challenge\":\"enc_challenge_1\",\"token\":\"" + VERIFICATION_TOKEN
                + "\",\"type\":\"url_verification\"}";
        String body = "{\"encrypt\":\"" + encrypt(ENCRYPT_KEY, plaintext) + "\"}";

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        assertThat(result.body()).containsEntry("challenge", "enc_challenge_1");
        verifyNoInteractions(mapper, queue);
    }

    @Test
    void urlVerificationFromOpenPlatformWithoutSignatureHeadersIsAccepted() {
        String plain = "{\"challenge\":\"ch_plain_1\",\"token\":\"" + VERIFICATION_TOKEN
                + "\",\"type\":\"url_verification\"}";
        FeishuWebhookResult r1 = service.handle(null, null, null, plain);
        assertThat(r1.status().value()).isEqualTo(200);
        assertThat(r1.body()).containsEntry("challenge", "ch_plain_1");

        String inner = "{\"challenge\":\"ch_enc_2\",\"token\":\"" + VERIFICATION_TOKEN
                + "\",\"type\":\"url_verification\"}";
        String encryptedBody = "{\"encrypt\":\"" + encrypt(ENCRYPT_KEY, inner) + "\"}";
        FeishuWebhookResult r2 = service.handle(null, null, null, encryptedBody);
        assertThat(r2.status().value()).isEqualTo(200);
        assertThat(r2.body()).containsEntry("challenge", "ch_enc_2");
        verifyNoInteractions(mapper, queue);

        String wrongToken = "{\"challenge\":\"ch_bad\",\"token\":\"wrong\",\"type\":\"url_verification\"}";
        assertThat(service.handle(null, null, null, wrongToken).status().value()).isEqualTo(401);

        properties.setVerificationToken("");
        assertThat(service.handle(null, null, null, plain).status().value()).isEqualTo(503);
    }

    @Test
    void businessEventWithoutTimestampOrSignatureStillRejected401() {
        String body = "{\"schema\":\"2.0\",\"header\":{\"event_id\":\"evt_nosign\",\"event_type\":\"im.message.receive_v1\"}}";
        FeishuWebhookResult result = service.handle(null, null, null, body);
        assertThat(result.status().value()).isEqualTo(401);
        assertThat(service.handle("9999999999", "n", "bad", body).status().value()).isEqualTo(401);
        verifyNoInteractions(mapper, queue);
    }

    @Test
    void urlVerificationTokenMismatchIsRejected() {
        String body = "{\"challenge\":\"3e8b1d\",\"token\":\"wrong-token\",\"type\":\"url_verification\"}";

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(401);
        assertThat(result.body()).containsEntry("msg", "invalid token");
    }

    @Test
    void invalidEncryptedPayloadIsRejectedWith400() {
        String body = "{\"encrypt\":\"not-base64!!\"}";

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(400);
        assertThat(result.body()).containsEntry("msg", "invalid encrypt payload");
        verifyNoInteractions(mapper, queue);
    }

    @Test
    void newEventIsPersistedReceivedEnqueuedWithFieldsAndAnsweredSuccess() {
        String body = eventEnvelope("fc_evt_001", "im.message.receive_v1");
        when(deduplicator.isDuplicate("fc_evt_001")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenReturn(1);

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        assertThat(result.body()).containsEntry("code", 0).containsEntry("msg", "success");

        ArgumentCaptor<WebhookEvent> eventCaptor = ArgumentCaptor.forClass(WebhookEvent.class);
        verify(mapper).insertIgnoreDuplicate(eventCaptor.capture());
        WebhookEvent saved = eventCaptor.getValue();
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getEventId()).isEqualTo("fc_evt_001");
        assertThat(saved.getEventType()).isEqualTo("im.message.receive_v1");
        assertThat(saved.getStatus()).isEqualTo("RECEIVED");
        assertThat(saved.getRetryCount()).isZero();
        assertThat(saved.getErrorMessage()).isEmpty();
        assertThat(saved.getTenantId()).isNull();
        assertThat(saved.getReceivedAt()).isNotNull();
        assertThat(saved.getPayload()).contains("\"schema\":\"2.0\"").contains("\"event_id\":\"fc_evt_001\"");

        verify(deduplicator).markHandled("fc_evt_001");
        verify(queue).enqueue(eq(saved), eq("tenant_key_1"), eq("cli_xxx"));
    }

    @Test
    void encryptedEventIsDecryptedBeforePersistAndEnqueue() {
        String plaintext = eventEnvelope("fc_evt_enc", "im.message.receive_v1");
        String body = "{\"encrypt\":\"" + encrypt(ENCRYPT_KEY, plaintext) + "\"}";
        when(deduplicator.isDuplicate("fc_evt_enc")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenReturn(1);

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        ArgumentCaptor<WebhookEvent> eventCaptor = ArgumentCaptor.forClass(WebhookEvent.class);
        verify(mapper).insertIgnoreDuplicate(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getEventId()).isEqualTo("fc_evt_enc");
        assertThat(eventCaptor.getValue().getEventType()).isEqualTo("im.message.receive_v1");
        assertThat(eventCaptor.getValue().getPayload()).doesNotContain("encrypt").contains("open_id");
        verify(queue).enqueue(eq(eventCaptor.getValue()), eq("tenant_key_1"), eq("cli_xxx"));
    }

    @Test
    void duplicateEventByRedisReturns200WithoutPersistOrEnqueue() {
        String body = eventEnvelope("fc_evt_dup_redis", "im.message.receive_v1");
        when(deduplicator.isDuplicate("fc_evt_dup_redis")).thenReturn(true);

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        assertThat(result.body()).containsEntry("code", 0).containsEntry("msg", "success");
        verify(mapper, never()).insertIgnoreDuplicate(any());
        verify(queue, never()).enqueue(any(), anyString(), anyString());
        verify(deduplicator, never()).markHandled(anyString());
    }

    @Test
    void duplicateEventByDbUniqueIndexReturns200WithoutEnqueue() {
        String body = eventEnvelope("fc_evt_dup_db", "im.message.receive_v1");
        when(deduplicator.isDuplicate("fc_evt_dup_db")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenReturn(0);

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        assertThat(result.body()).containsEntry("code", 0).containsEntry("msg", "success");
        verify(deduplicator).markHandled("fc_evt_dup_db");
        verify(queue, never()).enqueue(any(), anyString(), anyString());
    }

    @Test
    void unknownEventTypeStillReturns200AndIsEnqueued() {
        String body = eventEnvelope("fc_evt_unknown", "some.unknown.event_v1");
        when(deduplicator.isDuplicate("fc_evt_unknown")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenReturn(1);

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        assertThat(result.body()).containsEntry("code", 0).containsEntry("msg", "success");
        ArgumentCaptor<WebhookEvent> captor = ArgumentCaptor.forClass(WebhookEvent.class);
        verify(mapper).insertIgnoreDuplicate(captor.capture());
        assertThat(captor.getValue().getEventType()).isEqualTo("some.unknown.event_v1");
        verify(queue).enqueue(eq(captor.getValue()), eq("tenant_key_1"), eq("cli_xxx"));
    }

    @Test
    void invalidEventEnvelopeMissingEventIdIsRejectedWith400() {
        String body = "{\"schema\":\"2.0\",\"header\":{\"event_type\":\"im.message.receive_v1\"},\"event\":{}}";

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(400);
        assertThat(result.body()).containsEntry("msg", "invalid event envelope");
        verifyNoInteractions(mapper, queue);
    }

    @Test
    void persistFailureReturns500AndDoesNotMarkDedupOrEnqueue() {
        String body = eventEnvelope("fc_evt_dberr", "im.message.receive_v1");
        when(deduplicator.isDuplicate("fc_evt_dberr")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenThrow(new RuntimeException("db down"));

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(500);
        assertThat(result.body()).containsEntry("msg", "persist failed");
        verify(deduplicator, never()).markHandled(anyString());
        verify(queue, never()).enqueue(any(), anyString(), anyString());
    }

    @Test
    void queueFailureStillAnswers200BecauseEventIsPersisted() {
        String body = eventEnvelope("fc_evt_queueerr", "im.message.receive_v1");
        when(deduplicator.isDuplicate("fc_evt_queueerr")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenReturn(1);
        org.mockito.Mockito.doThrow(new RuntimeException("redis down"))
                .when(queue).enqueue(any(WebhookEvent.class), anyString(), anyString());

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        assertThat(result.body()).containsEntry("code", 0).containsEntry("msg", "success");
        verify(deduplicator).markHandled("fc_evt_queueerr");
    }

    @Test
    void missingEncryptKeyFailsClosedWith503() {
        properties.setEncryptKey("");

        FeishuWebhookResult result = callWithValidSignature("{}");

        assertThat(result.status().value()).isEqualTo(503);
        assertThat(result.body()).containsEntry("msg", "webhook not configured");
        verifyNoInteractions(mapper, queue, deduplicator);
    }

    @Test
    void malformedJsonBodyIsRejectedWith400() {
        FeishuWebhookResult result = callWithValidSignature("{not-json");

        assertThat(result.status().value()).isEqualTo(400);
        assertThat(result.body()).containsEntry("msg", "invalid body");
    }

    @Test
    void resultBodyIsPlainProtocolJsonNotUnifiedEnvelope() {
        String body = eventEnvelope("fc_evt_plain", "im.message.receive_v1");
        when(deduplicator.isDuplicate("fc_evt_plain")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenReturn(1);

        Map<String, Object> response = callWithValidSignature(body).body();

        assertThat(response).containsOnlyKeys("code", "msg");
        assertThat(response).doesNotContainKeys("errorCode", "data", "traceId");
    }

    private static String cardActionEnvelope(String eventId) {
        return """
                {"schema":"2.0","header":{"event_id":"%s","event_type":"card.action.trigger",
                "create_time":"1766471400000","tenant_key":"tenant_key_1","app_id":"cli_xxx"},
                "event":{"operator":{"open_id":"ou_op","user_id":"u_op"},
                "action":{"tag":"button","value":{"action":"CONFIRM_APPROVE",
                "confirmationId":"1938471029384759001","taskId":"1938471029384756100","version":0}},
                "context":{"open_message_id":"om_1","open_chat_id":"oc_1"}}}
                """.formatted(eventId);
    }

    @Test
    void cardActionIsHandledSynchronouslyWithToastAndNotEnqueued() {
        String body = cardActionEnvelope("fc_card_001");
        when(deduplicator.isDuplicate("fc_card_001")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenReturn(1);
        when(cardActionHandler.handle(any(WebhookEvent.class), any()))
                .thenReturn(new CardActionResult(FeishuWebhookResult.toast("success", "已确认，正在处理"),
                        true, "decision APPROVE accepted"));

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        assertThat(result.body()).containsKey("toast");
        assertThat(result.body()).doesNotContainKeys("code", "errorCode");
        @SuppressWarnings("unchecked")
        Map<String, Object> toast = (Map<String, Object>) result.body().get("toast");
        assertThat(toast).containsEntry("type", "success").containsEntry("content", "已确认，正在处理");
        verify(cardActionHandler).handle(any(WebhookEvent.class), any());
        verify(queue, never()).enqueue(any(), anyString(), anyString());
        verify(mapper).markProcessing(any(Long.class));
        verify(mapper).markFinished(any(Long.class), any(), eq("PROCESSED"), eq("decision APPROVE accepted"), any());
    }

    @Test
    void cardActionBusinessFailureReturnsWarningToastAndMarksProcessed() {
        String body = cardActionEnvelope("fc_card_002");
        when(deduplicator.isDuplicate("fc_card_002")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenReturn(1);
        when(cardActionHandler.handle(any(WebhookEvent.class), any()))
                .thenReturn(new CardActionResult(FeishuWebhookResult.toast("warning", "当前状态已变化，请刷新后重试。"),
                        false, "A0430:confirmation is not pending"));

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        Map<String, Object> toast = (Map<String, Object>) result.body().get("toast");
        assertThat(toast).containsEntry("type", "warning");
        verify(mapper).markFinished(any(Long.class), any(), eq("PROCESSED"),
                eq("A0430:confirmation is not pending"), any());
        verify(queue, never()).enqueue(any(), anyString(), anyString());
    }

    @Test
    void cardActionUnexpectedExceptionReturnsErrorToastAndMarksFailedRetryable() {
        String body = cardActionEnvelope("fc_card_003");
        when(deduplicator.isDuplicate("fc_card_003")).thenReturn(false);
        when(mapper.insertIgnoreDuplicate(any(WebhookEvent.class))).thenReturn(1);
        when(cardActionHandler.handle(any(WebhookEvent.class), any()))
                .thenThrow(new IllegalStateException("db down"));

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        Map<String, Object> toast = (Map<String, Object>) result.body().get("toast");
        assertThat(toast).containsEntry("type", "error");
        verify(mapper).markFailed(any(Long.class), eq(1), eq("db down"), isNull());
        verify(queue, never()).enqueue(any(), anyString(), anyString());
    }

    @Test
    void duplicateCardActionReturnsInfoToastWithoutHandlingAgain() {
        String body = cardActionEnvelope("fc_card_dup");
        when(deduplicator.isDuplicate("fc_card_dup")).thenReturn(true);

        FeishuWebhookResult result = callWithValidSignature(body);

        assertThat(result.status().value()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        Map<String, Object> toast = (Map<String, Object>) result.body().get("toast");
        assertThat(toast).containsEntry("type", "info");
        verifyNoInteractions(cardActionHandler);
        verify(mapper, never()).insertIgnoreDuplicate(any());
        verify(queue, never()).enqueue(any(), anyString(), anyString());
    }
}
