package com.yushou.api.monitoring;

import com.yushou.mapper.ExportTaskMapper;
import com.yushou.mapper.KnowledgeBaseReindexJobMapper;
import com.yushou.mapper.WebhookEventMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.PendingMessagesSummary;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * F1 队列积压指标单测：线程池 Gauge 实时读取、Redis（XPENDING / 死信流）与 DB（回调事件 / 重建任务 / 导出任务）
 * 定时采集、采集失败保留上次值。
 */
class QueueBacklogMetricsTest {

    private SimpleMeterRegistry registry;
    private StringRedisTemplate redisTemplate;
    private StreamOperations<String, Object, Object> streamOps;
    private WebhookEventMapper webhookEventMapper;
    private KnowledgeBaseReindexJobMapper reindexJobMapper;
    private ExportTaskMapper exportTaskMapper;
    private ThreadPoolTaskExecutor taskExecutor;
    private ThreadPoolTaskExecutor sseExecutor;
    private ThreadPoolTaskExecutor exportExecutor;
    private QueueBacklogMetrics metrics;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        registry = new SimpleMeterRegistry();
        redisTemplate = mock(StringRedisTemplate.class);
        streamOps = mock(StreamOperations.class);
        when(redisTemplate.opsForStream()).thenReturn(streamOps);
        webhookEventMapper = mock(WebhookEventMapper.class);
        reindexJobMapper = mock(KnowledgeBaseReindexJobMapper.class);
        exportTaskMapper = mock(ExportTaskMapper.class);
        taskExecutor = mockExecutor(5, 200, 4);
        sseExecutor = mockExecutor(1, 100, 2);
        exportExecutor = mockExecutor(0, 100, 0);
        metrics = new QueueBacklogMetrics(redisTemplate, webhookEventMapper, reindexJobMapper,
                exportTaskMapper, taskExecutor, sseExecutor, exportExecutor, registry);
    }

    private static ThreadPoolTaskExecutor mockExecutor(int queueSize, int queueCapacity, int active) {
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        when(executor.getQueueSize()).thenReturn(queueSize);
        when(executor.getQueueCapacity()).thenReturn(queueCapacity);
        when(executor.getActiveCount()).thenReturn(active);
        return executor;
    }

    private double gauge(String name, String... tags) {
        return registry.get(name).tags(tags).gauge().value();
    }

    @Test
    void initialExternalValuesAreNoDataMarker() {
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_EVENT_BACKLOG)).isEqualTo(-1.0);
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_EVENT_FAILED)).isEqualTo(-1.0);
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_STREAM_PENDING)).isEqualTo(-1.0);
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_DEAD_LETTER)).isEqualTo(-1.0);
        assertThat(gauge(QueueBacklogMetrics.KB_REINDEX_PENDING)).isEqualTo(-1.0);
        assertThat(gauge(QueueBacklogMetrics.KB_REINDEX_RUNNING)).isEqualTo(-1.0);
        assertThat(gauge(QueueBacklogMetrics.EXPORT_TASK_PENDING)).isEqualTo(-1.0);
    }

    @Test
    void executorGaugesAreTaggedAndReadLiveValues() {
        assertThat(gauge(QueueBacklogMetrics.EXECUTOR_QUEUE_SIZE, "executor", "task")).isEqualTo(5.0);
        assertThat(gauge(QueueBacklogMetrics.EXECUTOR_QUEUE_CAPACITY, "executor", "task")).isEqualTo(200.0);
        assertThat(gauge(QueueBacklogMetrics.EXECUTOR_ACTIVE_THREADS, "executor", "task")).isEqualTo(4.0);
        assertThat(gauge(QueueBacklogMetrics.EXECUTOR_QUEUE_SIZE, "executor", "sse")).isEqualTo(1.0);
        assertThat(gauge(QueueBacklogMetrics.EXECUTOR_QUEUE_SIZE, "executor", "export")).isEqualTo(0.0);

        when(taskExecutor.getQueueSize()).thenReturn(37);
        assertThat(gauge(QueueBacklogMetrics.EXECUTOR_QUEUE_SIZE, "executor", "task")).isEqualTo(37.0);
    }

    @Test
    void refreshCollectsRedisAndDatabaseBacklogs() {
        when(streamOps.size("yushou:webhook:dead")).thenReturn(2L);
        when(streamOps.pending("yushou:webhook:events", "yushou:webhook:consumers"))
                .thenReturn(new PendingMessagesSummary("yushou:webhook:consumers", 3L,
                        Range.closed("1-0", "2-0"), Map.of("yushou-api", 3L)));
        when(webhookEventMapper.selectCount(any())).thenReturn(12L, 1L);
        when(reindexJobMapper.selectCount(any())).thenReturn(4L, 1L);
        when(exportTaskMapper.selectCount(any())).thenReturn(6L);

        metrics.refresh();

        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_STREAM_PENDING)).isEqualTo(3.0);
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_DEAD_LETTER)).isEqualTo(2.0);
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_EVENT_BACKLOG)).isEqualTo(12.0);
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_EVENT_FAILED)).isEqualTo(1.0);
        assertThat(gauge(QueueBacklogMetrics.KB_REINDEX_PENDING)).isEqualTo(4.0);
        assertThat(gauge(QueueBacklogMetrics.KB_REINDEX_RUNNING)).isEqualTo(1.0);
        assertThat(gauge(QueueBacklogMetrics.EXPORT_TASK_PENDING)).isEqualTo(6.0);
    }

    @Test
    void refreshToleratesPartialFailuresAndKeepsPreviousValues() {
        when(streamOps.size("yushou:webhook:dead")).thenReturn(2L);
        when(streamOps.pending("yushou:webhook:events", "yushou:webhook:consumers"))
                .thenReturn(new PendingMessagesSummary("yushou:webhook:consumers", 3L,
                        Range.closed("1-0", "2-0"), Map.of("yushou-api", 3L)));
        when(webhookEventMapper.selectCount(any())).thenReturn(12L, 1L);
        when(reindexJobMapper.selectCount(any())).thenReturn(4L, 1L);
        when(exportTaskMapper.selectCount(any())).thenReturn(6L);
        metrics.refresh();

        // Redis pending 读取失败（如消费组不存在）只影响 pending，死信流照常刷新
        when(streamOps.pending("yushou:webhook:events", "yushou:webhook:consumers"))
                .thenThrow(new RuntimeException("NOGROUP"));
        when(streamOps.size("yushou:webhook:dead")).thenReturn(5L);
        // DB 整体不可用：异常被吞掉，保留上次值且不抛给调度线程
        doThrow(new RuntimeException("db down")).when(webhookEventMapper).selectCount(any());
        doThrow(new RuntimeException("db down")).when(reindexJobMapper).selectCount(any());
        doThrow(new RuntimeException("db down")).when(exportTaskMapper).selectCount(any());
        metrics.refresh();

        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_DEAD_LETTER)).isEqualTo(5.0);
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_STREAM_PENDING)).isEqualTo(3.0);
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_EVENT_BACKLOG)).isEqualTo(12.0);
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_EVENT_FAILED)).isEqualTo(1.0);
        assertThat(gauge(QueueBacklogMetrics.KB_REINDEX_PENDING)).isEqualTo(4.0);
        assertThat(gauge(QueueBacklogMetrics.KB_REINDEX_RUNNING)).isEqualTo(1.0);
        assertThat(gauge(QueueBacklogMetrics.EXPORT_TASK_PENDING)).isEqualTo(6.0);

        // Redis 整体不可用（opsForStream 抛异常）同样不影响 DB 采集
        when(redisTemplate.opsForStream()).thenThrow(new RuntimeException("redis down"));
        doReturn(9L).when(exportTaskMapper).selectCount(any());
        metrics.refresh();
        assertThat(gauge(QueueBacklogMetrics.WEBHOOK_DEAD_LETTER)).isEqualTo(5.0);
        assertThat(gauge(QueueBacklogMetrics.EXPORT_TASK_PENDING)).isEqualTo(9.0);
    }
}
