package com.yushou.api.modules.feishu.webhook;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 16.1 回调入队单测：Redis Streams 键名与入队字段（eventId/eventType/webhookEventId/tenantKey/appId/payload/receivedAt）。
 */
class FeishuWebhookQueueTest {

    @Test
    @SuppressWarnings("unchecked")
    void enqueueWritesExpectedStreamKeyAndFields() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        StreamOperations<String, Object, Object> streamOps = mock(StreamOperations.class);
        when(redisTemplate.opsForStream()).thenReturn(streamOps);
        when(streamOps.add(any(MapRecord.class))).thenReturn(RecordId.of("9000-0"));

        FeishuWebhookQueue queue = new FeishuWebhookQueue(redisTemplate);
        com.yushou.model.entity.WebhookEvent event = new com.yushou.model.entity.WebhookEvent();
        event.setId(1938471029384759001L);
        event.setEventId("fc_evt_001");
        event.setEventType("im.message.receive_v1");
        event.setPayload("{\"schema\":\"2.0\"}");
        event.setReceivedAt(java.time.OffsetDateTime.parse("2026-12-24T08:00:00Z"));

        RecordId recordId = queue.enqueue(event, "tenant_key_1", "cli_xxx");

        assertThat(recordId).isEqualTo(RecordId.of("9000-0"));
        ArgumentCaptor<MapRecord<String, Object, Object>> captor = ArgumentCaptor.forClass(MapRecord.class);
        verify(streamOps).add(captor.capture());
        MapRecord<String, Object, Object> record = captor.getValue();
        assertThat(record.getStream()).isEqualTo("yushou:webhook:events");
        Map<Object, Object> fields = record.getValue();
        assertThat(fields)
                .containsEntry("eventId", "fc_evt_001")
                .containsEntry("eventType", "im.message.receive_v1")
                .containsEntry("webhookEventId", "1938471029384759001")
                .containsEntry("tenantKey", "tenant_key_1")
                .containsEntry("appId", "cli_xxx")
                .containsEntry("payload", "{\"schema\":\"2.0\"}")
                .containsEntry("receivedAt", "2026-12-24T08:00:00Z")
                .hasSize(7);
    }
}
