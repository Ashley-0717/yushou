package com.yushou.api.modules.feishu.webhook;

import com.yushou.model.entity.WebhookEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 16.1 飞书回调事件入队（Redis Streams {@code yushou:webhook:events}）。
 *
 * <p>回调线程只做轻量入队（不在回调线程执行业务，保证 3 秒内应答）；
 * 后续由事件消费者（Step 6）按 {@code eventId}/{@code eventType} 消费并处理。</p>
 *
 * <p>Stream 字段统一为字符串键值：
 * {@code eventId}、{@code eventType}、{@code webhookEventId}、{@code tenantKey}、{@code appId}、
 * {@code payload}（解密后的明文 JSON）、{@code receivedAt}（UTC {@code yyyy-MM-dd'T'HH:mm:ss'Z'}）。</p>
 */
@Component
@RequiredArgsConstructor
public class FeishuWebhookQueue {

    /** 事件流键名（文档 2.7 / 16.1）。 */
    public static final String STREAM_KEY = "yushou:webhook:events";

    /** 6.4 死信流键名：重试耗尽的事件写入该流留痕，不再自动消费。 */
    public static final String DEAD_LETTER_STREAM = "yushou:webhook:dead";

    /** 入队字段名常量（消费者按此读取）。 */
    public static final String FIELD_EVENT_ID = "eventId";
    public static final String FIELD_EVENT_TYPE = "eventType";
    public static final String FIELD_WEBHOOK_EVENT_ID = "webhookEventId";
    public static final String FIELD_TENANT_KEY = "tenantKey";
    public static final String FIELD_APP_ID = "appId";
    public static final String FIELD_PAYLOAD = "payload";
    public static final String FIELD_RECEIVED_AT = "receivedAt";

    private static final DateTimeFormatter RECEIVED_AT_FORMAT = DateTimeFormatter.ISO_INSTANT;

    private final StringRedisTemplate redisTemplate;

    /**
     * 将已落库的 RECEIVED 事件写入 Redis Streams。
     *
     * @return Redis 生成的 Stream 记录 ID
     */
    public RecordId enqueue(WebhookEvent event, String tenantKey, String appId) {
        Map<String, String> fields = buildFields(event, tenantKey, appId);
        StreamOperations<String, Object, Object> ops = redisTemplate.opsForStream();
        MapRecord<String, Object, Object> record =
                StreamRecords.newRecord().in(STREAM_KEY).ofMap(new LinkedHashMap<>(fields));
        return ops.add(record);
    }

    /**
     * 6.4 将重试耗尽的事件写入死信流（字段：eventId / eventType / webhookEventId / payload / errorMessage / failedAt）。
     *
     * @return 死信流记录 ID
     */
    public RecordId enqueueDeadLetter(WebhookEvent event, String errorMessage, java.time.OffsetDateTime failedAt) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put(FIELD_EVENT_ID, event.getEventId());
        fields.put(FIELD_EVENT_TYPE, event.getEventType());
        fields.put(FIELD_WEBHOOK_EVENT_ID, event.getId() == null ? "" : String.valueOf(event.getId()));
        fields.put(FIELD_PAYLOAD, event.getPayload() == null ? "" : event.getPayload());
        fields.put("errorMessage", errorMessage == null ? "" : errorMessage);
        fields.put("failedAt", failedAt == null ? "" : DateTimeFormatter.ISO_INSTANT.format(failedAt.toInstant()));
        StreamOperations<String, Object, Object> ops = redisTemplate.opsForStream();
        MapRecord<String, Object, Object> record =
                StreamRecords.newRecord().in(DEAD_LETTER_STREAM).ofMap(new LinkedHashMap<>(fields));
        return ops.add(record);
    }

    /** 组装入队字段（独立方法便于单测校验字段集合与取值）。 */
    static Map<String, String> buildFields(WebhookEvent event, String tenantKey, String appId) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put(FIELD_EVENT_ID, event.getEventId());
        fields.put(FIELD_EVENT_TYPE, event.getEventType());
        fields.put(FIELD_WEBHOOK_EVENT_ID, event.getId() == null ? "" : String.valueOf(event.getId()));
        fields.put(FIELD_TENANT_KEY, tenantKey == null ? "" : tenantKey);
        fields.put(FIELD_APP_ID, appId == null ? "" : appId);
        fields.put(FIELD_PAYLOAD, event.getPayload() == null ? "" : event.getPayload());
        fields.put(FIELD_RECEIVED_AT, event.getReceivedAt() == null
                ? "" : RECEIVED_AT_FORMAT.format(event.getReceivedAt().toInstant()));
        return fields;
    }
}
