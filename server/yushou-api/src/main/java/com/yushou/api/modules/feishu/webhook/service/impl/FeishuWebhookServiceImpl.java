package com.yushou.api.modules.feishu.webhook.service.impl;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.FeishuProperties;
import com.yushou.api.modules.feishu.webhook.FeishuWebhookCrypto;
import com.yushou.api.modules.feishu.webhook.FeishuWebhookDeduplicator;
import com.yushou.api.modules.feishu.webhook.FeishuWebhookQueue;
import com.yushou.api.modules.feishu.webhook.FeishuWebhookResult;
import com.yushou.api.modules.feishu.webhook.consumer.CardActionHandler;
import com.yushou.api.modules.feishu.webhook.consumer.CardActionResult;
import com.yushou.api.modules.feishu.webhook.consumer.FeishuWebhookEventProcessor;
import com.yushou.api.modules.feishu.webhook.service.FeishuWebhookService;
import com.yushou.common.api.ErrorCode;
import com.yushou.mapper.WebhookEventMapper;
import com.yushou.model.entity.WebhookEvent;
import com.yushou.model.enums.WebhookEventStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/**
 * 16.1 飞书回调接入层实现（接口设计文档 2.12 / 16.1，任务清单 WP4 4.1）。
 *
 * <p>处理链路：解析原始报文并可选 AES 解密 {@code {"encrypt":"..."}} → {@code url_verification}
 * 走 verification_token 常量时间比对直接回 challenge（飞书后台该请求不带 X-Lark 签名头）；
 * 其余业务事件严格走 300 秒时间窗 → X-Lark 验签（SHA-256）→ 事件 v2 信封解析（schema/header.event_id/event_type）
 * → Redis 24h 去重（加速）→ {@code webhook_event} 落库 RECEIVED（{@code ON CONFLICT DO NOTHING} 判重）
 * → Redis Streams {@code yushou:webhook:events} 入队 → 200 {@code {"code":0,"msg":"success"}}。</p>
 *
 * <p>回调线程不执行业务、不查用户/租户映射，保证 3 秒内应答；未知事件类型同样落库入队并返回 200，
 * 避免飞书重推（消费端在 Step 6 按事件类型忽略并记日志）。</p>
 *
 * <p>例外：{@code card.action.trigger} 卡片回调要求同步返回 {@code {"toast":{...}}}，因此在本线程内
 * 落库后同步调用 {@link CardActionHandler}（确认决策只做状态流转 + 异步执行，满足 3 秒应答），
 * 不再入 Streams；业务失败回 warning/error toast，系统异常标记 FAILED 并返回 error toast。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeishuWebhookServiceImpl implements FeishuWebhookService {

    private static final String URL_VERIFICATION = "url_verification";
    private static final String EVENT_SCHEMA_V2 = "2.0";
    /** 16.1 事件 v2 信封：{header.event_id, header.event_type, ...}。 */
    private static final String FIELD_TYPE = "type";
    private static final String FIELD_ENCRYPT = "encrypt";
    private static final String FIELD_SCHEMA = "schema";
    private static final String FIELD_HEADER = "header";
    private static final String EVENT_CARD_ACTION = FeishuWebhookEventProcessor.EVENT_CARD_ACTION;
    private static final String CARD_DUPLICATE_TEXT = "该操作已处理，请勿重复点击。";
    private static final int MAX_ERROR_LENGTH = 500;

    private final FeishuProperties feishuProperties;
    private final FeishuWebhookCrypto crypto;
    private final WebhookEventMapper webhookEventMapper;
    private final FeishuWebhookDeduplicator deduplicator;
    private final FeishuWebhookQueue queue;
    private final CardActionHandler cardActionHandler;
    private final ObjectMapper objectMapper;

    @Override
    public FeishuWebhookResult handle(String timestamp, String nonce, String signature, String rawBody) {
        // 密钥未注入时 fail-closed：拒绝请求并提示运维补齐环境变量（不打印密钥）
        if (!crypto.hasEncryptKey()) {
            log.error("feishu webhook rejected: encrypt key is not configured");
            return FeishuWebhookResult.reject(HttpStatus.SERVICE_UNAVAILABLE, "webhook not configured");
        }
        if (!StringUtils.hasText(rawBody)) {
            return FeishuWebhookResult.reject(HttpStatus.BAD_REQUEST, "empty body");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (JsonProcessingException e) {
            log.warn("feishu webhook rejected: request body is not valid json");
            return FeishuWebhookResult.reject(HttpStatus.BAD_REQUEST, "invalid body");
        }
        if (root == null || !root.isObject()) {
            return FeishuWebhookResult.reject(HttpStatus.BAD_REQUEST, "invalid body");
        }

        // 加密信封：{ "encrypt": "base64..." } → 解密后再解析（明文请求按原样处理，兼容未开加密策略）
        JsonNode encryptNode = root.get(FIELD_ENCRYPT);
        if (encryptNode != null && !encryptNode.isNull()) {
            if (!encryptNode.isTextual()) {
                return FeishuWebhookResult.reject(HttpStatus.BAD_REQUEST, "invalid encrypt payload");
            }
            String plaintext;
            try {
                plaintext = crypto.decrypt(encryptNode.asText());
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                log.warn("feishu webhook rejected: decrypt failed ({})", e.getClass().getSimpleName());
                return FeishuWebhookResult.reject(HttpStatus.BAD_REQUEST, "invalid encrypt payload");
            }
            try {
                root = objectMapper.readTree(plaintext);
            } catch (JsonProcessingException e) {
                log.warn("feishu webhook rejected: decrypted body is not valid json");
                return FeishuWebhookResult.reject(HttpStatus.BAD_REQUEST, "invalid encrypt payload");
            }
            if (root == null || !root.isObject()) {
                return FeishuWebhookResult.reject(HttpStatus.BAD_REQUEST, "invalid encrypt payload");
            }
        }

        // ① URL 验证：飞书后台真实 url_verification 请求不携带 X-Lark-Timestamp/Signature 头，
        // 必须先解密报文识别类型，并以 verification_token 强校验（AES 密钥/常量时间比对）后直接返回 challenge。
        if (URL_VERIFICATION.equals(textOrNull(root.get(FIELD_TYPE)))) {
            return handleUrlVerification(root);
        }

        // ② 业务事件与卡片回调：严格 300 秒时间窗 + X-Lark 签名验证（基于原始未解密报文）
        long nowEpochSeconds = Instant.now().getEpochSecond();
        if (!crypto.isTimestampValid(timestamp, nowEpochSeconds)) {
            log.warn("feishu webhook rejected: timestamp missing or outside 300s window");
            return FeishuWebhookResult.reject(HttpStatus.UNAUTHORIZED, "invalid timestamp");
        }
        if (!crypto.verifySignature(timestamp, nonce, signature, rawBody)) {
            log.warn("feishu webhook rejected: signature mismatch");
            return FeishuWebhookResult.reject(HttpStatus.UNAUTHORIZED, "invalid signature");
        }
        // ③ 事件 v2 信封：schema=2.0 + header.event_id/event_type
        return handleEvent(root);
    }

    private FeishuWebhookResult handleUrlVerification(JsonNode root) {
        String expectedToken = feishuProperties.getVerificationToken();
        if (!StringUtils.hasText(expectedToken)) {
            log.error("feishu url_verification rejected: verification token is not configured");
            return FeishuWebhookResult.reject(HttpStatus.SERVICE_UNAVAILABLE, "webhook token not configured");
        }
        String providedToken = textOrNull(root.get("token"));
        if (providedToken == null
                || !MessageDigest.isEqual(expectedToken.getBytes(StandardCharsets.UTF_8),
                providedToken.getBytes(StandardCharsets.UTF_8))) {
            log.warn("feishu url_verification rejected: verification token mismatch");
            return FeishuWebhookResult.reject(HttpStatus.UNAUTHORIZED, "invalid token");
        }
        String challenge = textOrNull(root.get("challenge"));
        if (!StringUtils.hasText(challenge)) {
            return FeishuWebhookResult.reject(HttpStatus.BAD_REQUEST, "missing challenge");
        }
        log.info("feishu url_verification accepted");
        return FeishuWebhookResult.challenge(challenge);
    }

    private FeishuWebhookResult handleEvent(JsonNode root) {
        JsonNode header = root.get(FIELD_HEADER);
        String schema = textOrNull(root.get(FIELD_SCHEMA));
        String eventId = header != null && header.isObject() ? textOrNull(header.get("event_id")) : null;
        String eventType = header != null && header.isObject() ? textOrNull(header.get("event_type")) : null;
        if (!EVENT_SCHEMA_V2.equals(schema) || header == null || !header.isObject()
                || !StringUtils.hasText(eventId) || !StringUtils.hasText(eventType)) {
            log.warn("feishu webhook rejected: invalid event v2 envelope");
            return FeishuWebhookResult.reject(HttpStatus.BAD_REQUEST, "invalid event envelope");
        }
        String tenantKey = Objects.requireNonNullElse(textOrNull(header.get("tenant_key")), "");
        String appId = Objects.requireNonNullElse(textOrNull(header.get("app_id")), "");

        // 卡片回调需同步返回 toast（3 秒内应答），独立处理：落库后同步决策，不入 Streams
        if (EVENT_CARD_ACTION.equals(eventType)) {
            return handleCardAction(root, eventId, eventType);
        }

        // Redis 24h 去重（加速层）：命中直接返回 200 success，不重复落库/入队
        if (deduplicator.isDuplicate(eventId)) {
            log.info("feishu webhook duplicate ignored (redis): eventId={}, eventType={}", eventId, eventType);
            return FeishuWebhookResult.success();
        }

        WebhookEvent event = buildEvent(root, eventId, eventType);
        int inserted;
        try {
            inserted = webhookEventMapper.insertIgnoreDuplicate(event);
        } catch (RuntimeException e) {
            // 落库失败交给飞书重试（不写 Redis 去重标记）
            log.error("feishu webhook persist failed: eventId={}, eventType={}, error={}",
                    eventId, eventType, e.getClass().getSimpleName());
            return FeishuWebhookResult.reject(HttpStatus.INTERNAL_SERVER_ERROR, "persist failed");
        }
        if (inserted == 0) {
            // 数据库唯一索引 uk_webhook_event 判重（事实来源）
            deduplicator.markHandled(eventId);
            log.info("feishu webhook duplicate ignored (db): eventId={}, eventType={}", eventId, eventType);
            return FeishuWebhookResult.success();
        }

        deduplicator.markHandled(eventId);
        // 轻量入队；入队失败仍返回 200（事件已以 RECEIVED 落库，避免飞书重推被去重吞掉）
        try {
            queue.enqueue(event, tenantKey, appId);
        } catch (RuntimeException e) {
            log.error("feishu webhook enqueue failed: eventId={}, webhookEventId={}, error={}",
                    eventId, event.getId(), e.getClass().getSimpleName());
        }
        log.info("feishu webhook accepted: eventId={}, eventType={}, webhookEventId={}",
                eventId, eventType, event.getId());
        return FeishuWebhookResult.success();
    }

    /**
     * 16.1 卡片回调同步处理：去重 → 落库 RECEIVED → PROCESSING → 同步决策 → 写 PROCESSED / FAILED → 返回 toast。
     */
    private FeishuWebhookResult handleCardAction(JsonNode root, String eventId, String eventType) {
        if (deduplicator.isDuplicate(eventId)) {
            log.info("feishu card callback duplicate ignored (redis): eventId={}", eventId);
            return FeishuWebhookResult.toast("info", CARD_DUPLICATE_TEXT);
        }
        WebhookEvent event = buildEvent(root, eventId, eventType);
        int inserted;
        try {
            inserted = webhookEventMapper.insertIgnoreDuplicate(event);
        } catch (RuntimeException e) {
            log.error("feishu card callback persist failed: eventId={}, error={}",
                    eventId, e.getClass().getSimpleName());
            return FeishuWebhookResult.toast("error", ErrorCode.INTERNAL_ERROR.getUserTip());
        }
        if (inserted == 0) {
            deduplicator.markHandled(eventId);
            log.info("feishu card callback duplicate ignored (db): eventId={}", eventId);
            return FeishuWebhookResult.toast("info", CARD_DUPLICATE_TEXT);
        }
        deduplicator.markHandled(eventId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        try {
            webhookEventMapper.markProcessing(event.getId());
            CardActionResult result = cardActionHandler.handle(event, root);
            webhookEventMapper.markFinished(event.getId(), event.getTenantId(), "PROCESSED",
                    truncate(result.detail()), now);
            log.info("feishu card callback handled: eventId={}, success={}", eventId, result.success());
            return result.response();
        } catch (RuntimeException e) {
            String message = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            log.warn("feishu card callback failed: eventId={}, error={}", eventId, message);
            try {
                webhookEventMapper.markFailed(event.getId(), 1, message, null);
            } catch (RuntimeException ex) {
                log.warn("feishu card callback mark failed error: eventId={}, error={}",
                        eventId, ex.getClass().getSimpleName());
            }
            return FeishuWebhookResult.toast("error", ErrorCode.INTERNAL_ERROR.getUserTip());
        }
    }

    /** 构造待落库的 RECEIVED 事件（id 预生成雪花 ID；payload 存解密后的明文 JSON）。 */
    private static WebhookEvent buildEvent(JsonNode root, String eventId, String eventType) {
        WebhookEvent event = new WebhookEvent();
        event.setId(IdWorker.getId());
        event.setEventId(eventId);
        // 飞书 header.tenant_key 不是平台 tenant_id：映射关系由消费端按开放平台用户身份解析（回调线程不查库）
        event.setTenantId(null);
        event.setEventType(eventType);
        // 存解密后的完整事件明文 JSON（payload 列 JSONB）
        event.setPayload(root.toString());
        event.setStatus(WebhookEventStatus.RECEIVED.name());
        event.setRetryCount(0);
        event.setErrorMessage("");
        event.setReceivedAt(OffsetDateTime.now(ZoneOffset.UTC));
        return event;
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_ERROR_LENGTH ? value : value.substring(0, MAX_ERROR_LENGTH);
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }
}
