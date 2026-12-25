package com.yushou.api.modules.feishu.webhook.consumer;

import com.yushou.api.modules.feishu.webhook.FeishuWebhookQueue;
import com.yushou.mapper.WebhookEventMapper;
import com.yushou.model.entity.WebhookEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStreamCommands;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 6.4 Webhook 消费组单测：新事件消费 + ACK、幂等跳过、失败可重试、重试耗尽写死信、失败事件重试入队、Redis 异常兜底。
 */
class FeishuWebhookStreamConsumerTest {

    private StringRedisTemplate redisTemplate;
    private StreamOperations<String, Object, Object> streamOps;
    private WebhookEventMapper webhookEventMapper;
    private FeishuWebhookEventProcessor processor;
    private FeishuWebhookQueue queue;
    private FeishuWebhookStreamConsumer consumer;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        streamOps = mock(StreamOperations.class);
        when(redisTemplate.opsForStream()).thenReturn(streamOps);
        webhookEventMapper = mock(WebhookEventMapper.class);
        processor = mock(FeishuWebhookEventProcessor.class);
        queue = mock(FeishuWebhookQueue.class);
        consumer = new FeishuWebhookStreamConsumer(redisTemplate, webhookEventMapper, processor, queue,
                20, 3, "yushou-api");
    }

    private MapRecord<String, Object, Object> record(String recordId, String eventId, String webhookEventId) {
        Map<Object, Object> fields = new LinkedHashMap<>();
        fields.put(FeishuWebhookQueue.FIELD_EVENT_ID, eventId);
        fields.put(FeishuWebhookQueue.FIELD_EVENT_TYPE, "im.message.receive_v1");
        fields.put(FeishuWebhookQueue.FIELD_WEBHOOK_EVENT_ID, webhookEventId);
        fields.put(FeishuWebhookQueue.FIELD_PAYLOAD, "{}");
        return MapRecord.<String, Object, Object>create(FeishuWebhookQueue.STREAM_KEY, fields)
                .withId(RecordId.of(recordId));
    }

    private WebhookEvent event(long id, String status, int retryCount) {
        WebhookEvent event = new WebhookEvent();
        event.setId(id);
        event.setEventId("fc_1");
        event.setEventType("im.message.receive_v1");
        event.setStatus(status);
        event.setRetryCount(retryCount);
        event.setPayload("{}");
        return event;
    }

    @SuppressWarnings("unchecked")
    private void stubReads(MapRecord<String, Object, Object> freshRecord) {
        List<MapRecord<String, Object, Object>> fresh = freshRecord == null ? List.of() : List.of(freshRecord);
        List<MapRecord<String, Object, Object>> empty = List.of();
        when(streamOps.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset[].class)))
                .thenReturn(fresh, empty);
    }

    @Test
    void pollConsumesFreshRecordMarksProcessedAndAcknowledges() {
        MapRecord<String, Object, Object> record = record("1-0", "fc_1", "9001");
        stubReads(record);
        WebhookEvent event = event(9001L, "RECEIVED", 0);
        when(webhookEventMapper.selectById(9001L)).thenReturn(event);
        when(processor.process(event)).thenReturn(WebhookHandleResult.processed("submitted"));

        consumer.poll();

        verify(webhookEventMapper).markProcessing(9001L);
        verify(processor).process(event);
        verify(webhookEventMapper).markFinished(eq(9001L), isNull(), eq("PROCESSED"), eq(""), any());
        verify(streamOps).acknowledge(eq(FeishuWebhookQueue.STREAM_KEY),
                eq(FeishuWebhookStreamConsumer.CONSUMER_GROUP), any(RecordId[].class));
        verifyNoInteractions(queue);
    }

    @Test
    void ignoredOutcomeIsPersistedAsIgnoredWithDetail() {
        MapRecord<String, Object, Object> record = record("2-0", "fc_2", "9002");
        stubReads(record);
        WebhookEvent event = event(9002L, "RECEIVED", 0);
        when(webhookEventMapper.selectById(9002L)).thenReturn(event);
        when(processor.process(event)).thenReturn(WebhookHandleResult.ignored("group not authorized"));

        consumer.poll();

        verify(webhookEventMapper).markFinished(eq(9002L), isNull(), eq("IGNORED"), eq("group not authorized"), any());
    }

    @Test
    void alreadyProcessedEventIsSkippedButAcknowledged() {
        MapRecord<String, Object, Object> record = record("3-0", "fc_3", "9003");
        stubReads(record);
        when(webhookEventMapper.selectById(9003L)).thenReturn(event(9003L, "PROCESSED", 0));

        consumer.poll();

        verify(processor, never()).process(any());
        verify(webhookEventMapper, never()).markProcessing(anyLong());
        verify(streamOps).acknowledge(eq(FeishuWebhookQueue.STREAM_KEY),
                eq(FeishuWebhookStreamConsumer.CONSUMER_GROUP), any(RecordId[].class));
    }

    @Test
    void processingFailureMarksFailedRetryableAndAcknowledges() {
        MapRecord<String, Object, Object> record = record("4-0", "fc_4", "9004");
        stubReads(record);
        WebhookEvent event = event(9004L, "RECEIVED", 0);
        when(webhookEventMapper.selectById(9004L)).thenReturn(event);
        when(processor.process(event)).thenThrow(new RuntimeException("db down"));

        consumer.poll();

        verify(webhookEventMapper).markFailed(9004L, 1, "db down", null);
        verify(streamOps).acknowledge(eq(FeishuWebhookQueue.STREAM_KEY),
                eq(FeishuWebhookStreamConsumer.CONSUMER_GROUP), any(RecordId[].class));
        verifyNoInteractions(queue);
    }

    @Test
    void exhaustedRetriesWriteDeadLetterAndTerminalFailed() {
        consumer = new FeishuWebhookStreamConsumer(redisTemplate, webhookEventMapper, processor, queue,
                20, 2, "yushou-api");
        MapRecord<String, Object, Object> record = record("5-0", "fc_5", "9005");
        stubReads(record);
        WebhookEvent event = event(9005L, "FAILED", 1);
        when(webhookEventMapper.selectById(9005L)).thenReturn(event);
        when(processor.process(event)).thenThrow(new RuntimeException("still broken"));

        consumer.poll();

        verify(webhookEventMapper).markFailed(eq(9005L), eq(2), eq("still broken"), any());
        verify(queue).enqueueDeadLetter(eq(event), eq("still broken"), any());
        verify(streamOps).acknowledge(eq(FeishuWebhookQueue.STREAM_KEY),
                eq(FeishuWebhookStreamConsumer.CONSUMER_GROUP), any(RecordId[].class));
    }

    @Test
    void missingWebhookEventRecordIsAcknowledgedWithoutProcessing() {
        MapRecord<String, Object, Object> record = record("6-0", "fc_6", "9006");
        stubReads(record);
        when(webhookEventMapper.selectById(9006L)).thenReturn(null);

        consumer.poll();

        verify(processor, never()).process(any());
        verify(streamOps).acknowledge(eq(FeishuWebhookQueue.STREAM_KEY),
                eq(FeishuWebhookStreamConsumer.CONSUMER_GROUP), any(RecordId[].class));
    }

    @Test
    void retrySweepReEnqueuesFailedEventsUnderMaxRetries() {
        WebhookEvent failed = event(9010L, "FAILED", 1);
        when(webhookEventMapper.selectList(any())).thenReturn(List.of(failed));

        consumer.retryFailedEvents();

        verify(queue).enqueue(failed, "", "");
    }

    @Test
    void pollSwallowsRedisFailures() {
        when(streamOps.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset[].class)))
                .thenThrow(new RuntimeException("redis down"));

        assertThatCode(() -> consumer.poll()).doesNotThrowAnyException();
        verify(processor, never()).process(any());
    }

    @Test
    void pollRecoversPendingRecordsFromConsumerPendingList() {
        List<MapRecord<String, Object, Object>> empty = List.of();
        MapRecord<String, Object, Object> pendingRecord = record("7-0", "fc_7", "9007");
        when(streamOps.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset[].class)))
                .thenReturn(empty, List.of(pendingRecord));
        WebhookEvent event = event(9007L, "PROCESSING", 0);
        when(webhookEventMapper.selectById(9007L)).thenReturn(event);
        when(processor.process(event)).thenReturn(WebhookHandleResult.processed("recovered"));

        consumer.poll();

        verify(processor).process(event);
        verify(webhookEventMapper).markFinished(eq(9007L), isNull(), eq("PROCESSED"), eq(""), any());
        verify(streamOps, times(1)).acknowledge(eq(FeishuWebhookQueue.STREAM_KEY),
                eq(FeishuWebhookStreamConsumer.CONSUMER_GROUP), any(RecordId[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void wrappedBusyGroupExceptionIsRecognizedAndGroupNotRecreated() {
        // Spring 把 Lettuce RedisBusyException 包装成 RedisSystemException("Error in execution", ...)，
        // 最外层 message 不含 BUSYGROUP，必须沿 cause 链识别，否则每次 poll 都重复建组
        RedisSystemException wrapped = new RedisSystemException("Error in execution",
                new IllegalStateException("BUSYGROUP Consumer Group name already exists"));
        when(redisTemplate.execute(any(RedisCallback.class))).thenThrow(wrapped);
        stubReads(null);

        consumer.poll();
        consumer.poll();

        verify(redisTemplate, times(1)).execute(any(RedisCallback.class));
        verify(streamOps, times(4)).read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset[].class));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void ensureGroupCreatesGroupWithMkStreamOnRawConnection() {
        stubReads(null);

        consumer.poll();

        ArgumentCaptor<RedisCallback> captor = ArgumentCaptor.forClass(RedisCallback.class);
        verify(redisTemplate).execute(captor.capture());
        RedisConnection connection = mock(RedisConnection.class);
        RedisStreamCommands commands = mock(RedisStreamCommands.class);
        when(connection.streamCommands()).thenReturn(commands);
        captor.getValue().doInRedis(connection);
        verify(commands).xGroupCreate(eq(FeishuWebhookQueue.STREAM_KEY.getBytes(StandardCharsets.UTF_8)),
                eq(FeishuWebhookStreamConsumer.CONSUMER_GROUP), any(ReadOffset.class), eq(true));
    }

    @Test
    @SuppressWarnings("unchecked")
    void nonBusyGroupFailureKeepsRetryingGroupCreation() {
        when(redisTemplate.execute(any(RedisCallback.class))).thenThrow(new RuntimeException("redis down"));
        stubReads(null);

        consumer.poll();
        consumer.poll();

        verify(redisTemplate, times(2)).execute(any(RedisCallback.class));
    }
}
