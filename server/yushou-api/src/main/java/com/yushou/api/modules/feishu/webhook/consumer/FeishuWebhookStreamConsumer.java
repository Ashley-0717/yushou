package com.yushou.api.modules.feishu.webhook.consumer;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yushou.api.modules.feishu.webhook.FeishuWebhookQueue;
import com.yushou.mapper.WebhookEventMapper;
import com.yushou.model.entity.WebhookEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * 6.4 飞书 Webhook 事件消费者（Redis Streams 消费组 + 重试 + 死信）。
 *
 * <p>消费模型：</p>
 * <ul>
 *   <li>消费组 {@code yushou:webhook:consumers}（stream {@code yushou:webhook:events}），消费者名默认
 *       {@code yushou-api}；每次 poll 先 {@code XREADGROUP ... >} 读取新事件，再读取本消费者 pending 列表
 *       （{@code XREADGROUP ... 0}）恢复崩溃遗留消息；</li>
 *   <li>每条记录按 {@code webhookEventId} 加载 {@code webhook_event}：已是 PROCESSED / IGNORED 直接 ACK 幂等跳过；
 *       否则置 PROCESSING → 调 {@link FeishuWebhookEventProcessor} → 写 PROCESSED / IGNORED 终态；</li>
 *   <li>处理异常：{@code retry_count+1} 写 FAILED（可重试，processed_at 保持空）；达到
 *       {@code max-retries} 后写终态 FAILED（processed_at=now）并投递死信流 {@code yushou:webhook:dead}；</li>
 *   <li>重试调度（默认每 60 秒）：扫描 {@code status='FAILED' AND retry_count < max-retries} 的事件重新入队，
 *       形成退避重试；全程不使用 ShedLock（Q7）。</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "yushou.feishu.webhook-consumer", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class FeishuWebhookStreamConsumer {

    private static final Logger log = LoggerFactory.getLogger(FeishuWebhookStreamConsumer.class);

    /** 16.1 消费组名。 */
    public static final String CONSUMER_GROUP = "yushou:webhook:consumers";

    private static final int MAX_ERROR_LENGTH = 500;

    private final StringRedisTemplate redisTemplate;
    private final WebhookEventMapper webhookEventMapper;
    private final FeishuWebhookEventProcessor processor;
    private final FeishuWebhookQueue queue;
    private final int batchSize;
    private final int maxRetries;
    private final String consumerName;
    private volatile boolean groupReady;

    public FeishuWebhookStreamConsumer(StringRedisTemplate redisTemplate,
                                       WebhookEventMapper webhookEventMapper,
                                       FeishuWebhookEventProcessor processor,
                                       FeishuWebhookQueue queue,
                                       @Value("${yushou.feishu.webhook-consumer.batch-size:20}") int batchSize,
                                       @Value("${yushou.feishu.webhook-consumer.max-retries:3}") int maxRetries,
                                       @Value("${yushou.feishu.webhook-consumer.consumer-name:yushou-api}")
                                       String consumerName) {
        this.redisTemplate = redisTemplate;
        this.webhookEventMapper = webhookEventMapper;
        this.processor = processor;
        this.queue = queue;
        this.batchSize = Math.max(1, batchSize);
        this.maxRetries = Math.max(1, maxRetries);
        this.consumerName = consumerName == null || consumerName.isBlank() ? "yushou-api" : consumerName;
    }

    /** 轮询新事件与 pending 恢复。 */
    @Scheduled(fixedDelayString = "${yushou.feishu.webhook-consumer.poll-interval-ms:1000}")
    public void poll() {
        try {
            ensureGroup();
            StreamOperations<String, Object, Object> ops = redisTemplate.opsForStream();
            Consumer consumer = Consumer.from(CONSUMER_GROUP, consumerName);
            List<MapRecord<String, Object, Object>> fresh = ops.read(consumer,
                    StreamReadOptions.empty().count(batchSize),
                    StreamOffset.create(FeishuWebhookQueue.STREAM_KEY, ReadOffset.lastConsumed()));
            consumeAll(fresh, ops);
            List<MapRecord<String, Object, Object>> pending = ops.read(consumer,
                    StreamReadOptions.empty().count(batchSize),
                    StreamOffset.create(FeishuWebhookQueue.STREAM_KEY, ReadOffset.from("0")));
            consumeAll(pending, ops);
        } catch (RuntimeException e) {
            log.warn("feishu webhook stream poll error: {}", e.getClass().getSimpleName());
        }
    }

    /** 重试调度：将可重试的 FAILED 事件重新入队（默认每 60 秒）。 */
    @Scheduled(fixedDelayString = "${yushou.feishu.webhook-consumer.retry-interval-ms:60000}")
    public void retryFailedEvents() {
        try {
            List<WebhookEvent> failed = webhookEventMapper.selectList(Wrappers.<WebhookEvent>lambdaQuery()
                    .eq(WebhookEvent::getStatus, "FAILED")
                    .lt(WebhookEvent::getRetryCount, maxRetries)
                    .orderByAsc(WebhookEvent::getReceivedAt)
                    .last("LIMIT " + batchSize));
            if (failed == null || failed.isEmpty()) {
                return;
            }
            for (WebhookEvent event : failed) {
                try {
                    queue.enqueue(event, "", "");
                } catch (RuntimeException e) {
                    log.warn("feishu webhook retry enqueue failed: eventId={}, error={}",
                            event.getEventId(), e.getClass().getSimpleName());
                    break;
                }
            }
        } catch (RuntimeException e) {
            log.warn("feishu webhook retry sweep error: {}", e.getClass().getSimpleName());
        }
    }

    private void consumeAll(List<MapRecord<String, Object, Object>> records,
                            StreamOperations<String, Object, Object> ops) {
        if (records == null || records.isEmpty()) {
            return;
        }
        for (MapRecord<String, Object, Object> record : records) {
            consume(record, ops);
        }
    }

    private void consume(MapRecord<String, Object, Object> record, StreamOperations<String, Object, Object> ops) {
        Map<Object, Object> fields = record.getValue();
        String eventId = text(fields.get(FeishuWebhookQueue.FIELD_EVENT_ID));
        String webhookEventIdRaw = text(fields.get(FeishuWebhookQueue.FIELD_WEBHOOK_EVENT_ID));
        Long webhookEventId = parseLong(webhookEventIdRaw);
        try {
            WebhookEvent event = webhookEventId == null ? null : webhookEventMapper.selectById(webhookEventId);
            if (event == null) {
                log.warn("feishu webhook event not found, skip: eventId={}, webhookEventId={}",
                        eventId, webhookEventIdRaw);
                return;
            }
            String status = event.getStatus();
            if ("PROCESSED".equals(status) || "IGNORED".equals(status)) {
                return;
            }
            webhookEventMapper.markProcessing(event.getId());
            WebhookHandleResult result = processor.process(event);
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            if (result.status() == com.yushou.model.enums.WebhookEventStatus.IGNORED) {
                webhookEventMapper.markFinished(event.getId(), event.getTenantId(), "IGNORED",
                        truncate(result.detail()), now);
            } else {
                webhookEventMapper.markFinished(event.getId(), event.getTenantId(), "PROCESSED", "", now);
            }
        } catch (RuntimeException e) {
            handleFailure(eventId, webhookEventId, e);
        } finally {
            acknowledge(ops, record);
        }
    }

    private void handleFailure(String eventId, Long webhookEventId, RuntimeException e) {
        String message = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        log.warn("feishu webhook event process failed: eventId={}, error={}", eventId, message);
        if (webhookEventId == null) {
            return;
        }
        try {
            WebhookEvent current = webhookEventMapper.selectById(webhookEventId);
            if (current == null) {
                return;
            }
            int retryCount = (current.getRetryCount() == null ? 0 : current.getRetryCount()) + 1;
            if (retryCount >= maxRetries) {
                OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
                webhookEventMapper.markFailed(webhookEventId, retryCount, message, now);
                try {
                    queue.enqueueDeadLetter(current, message, now);
                } catch (RuntimeException ex) {
                    log.warn("feishu webhook dead-letter enqueue failed: eventId={}, error={}",
                            eventId, ex.getClass().getSimpleName());
                }
            } else {
                webhookEventMapper.markFailed(webhookEventId, retryCount, message, null);
            }
        } catch (RuntimeException ex) {
            log.warn("feishu webhook record failure error: eventId={}, error={}", eventId,
                    ex.getClass().getSimpleName());
        }
    }

    private void ensureGroup() {
        if (groupReady) {
            return;
        }
        try {
            // MKSTREAM=true：stream 尚不存在时也能建组，避免首条事件到达前每秒建组失败
            redisTemplate.execute((RedisCallback<String>) connection -> connection.streamCommands()
                    .xGroupCreate(FeishuWebhookQueue.STREAM_KEY.getBytes(StandardCharsets.UTF_8),
                            CONSUMER_GROUP, ReadOffset.from("0"), true));
            groupReady = true;
        } catch (RuntimeException e) {
            if (isBusyGroup(e)) {
                groupReady = true;
            } else {
                log.debug("feishu webhook consumer group not ready: {}", e.getClass().getSimpleName());
            }
        }
    }

    /**
     * 判断异常链中是否为 BUSYGROUP（消费组已存在）。
     * Spring Data Redis 会把 Lettuce 的 {@code RedisBusyException} 包装成
     * {@code RedisSystemException("Error in execution", ...)}，最外层 message 不含 BUSYGROUP，
     * 必须沿 cause 链查找，否则 groupReady 永远为假、每次 poll 都重复建组。
     */
    private static boolean isBusyGroup(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 10; depth++) {
            String message = current.getMessage();
            if (message != null && message.contains("BUSYGROUP")) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return false;
    }

    private void acknowledge(StreamOperations<String, Object, Object> ops,
                             MapRecord<String, Object, Object> record) {
        try {
            ops.acknowledge(FeishuWebhookQueue.STREAM_KEY, CONSUMER_GROUP, record.getId());
        } catch (RuntimeException e) {
            log.warn("feishu webhook ack failed: id={}, error={}", record.getId(), e.getClass().getSimpleName());
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static Long parseLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_ERROR_LENGTH ? value : value.substring(0, MAX_ERROR_LENGTH);
    }
}
