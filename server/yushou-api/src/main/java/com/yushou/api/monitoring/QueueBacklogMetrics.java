package com.yushou.api.monitoring;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yushou.api.config.AsyncConfig;
import com.yushou.api.modules.feishu.webhook.FeishuWebhookQueue;
import com.yushou.api.modules.feishu.webhook.consumer.FeishuWebhookStreamConsumer;
import com.yushou.model.entity.ExportTask;
import com.yushou.model.entity.KnowledgeBaseReindexJob;
import com.yushou.model.entity.WebhookEvent;
import com.yushou.mapper.ExportTaskMapper;
import com.yushou.mapper.KnowledgeBaseReindexJobMapper;
import com.yushou.mapper.WebhookEventMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.stream.PendingMessagesSummary;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

/**
 * F1 队列积压指标采集（Prometheus 告警规则与 Grafana 看板使用）。
 *
 * <p>采集对象：</p>
 * <ul>
 *   <li>进程内线程池（{@code yushouTaskExecutor} / {@code yushouSseExecutor} / {@code exportExecutor}）：
 *       队列任务数、队列容量、活跃线程数（Gauge 直接绑定 {@link ThreadPoolTaskExecutor}，抓取时实时读取）；</li>
 *   <li>飞书回调事件（16.1）：{@code webhook_event} 中 RECEIVED/PROCESSING 待处理数、可重试 FAILED 数，
 *       Redis Stream {@code yushou:webhook:events} 消费组待确认数（XPENDING）与死信流 {@code yushou:webhook:dead} 长度；</li>
 *   <li>知识库重建任务（7.9）：{@code knowledge_base_reindex_job} 中 PENDING / RUNNING 数；</li>
 *   <li>导出任务（14.4）：{@code export_task} 中 PENDING 数。</li>
 * </ul>
 *
 * <p>外部存储（Redis / DB）由 {@link #refresh()} 定时刷新到 {@link AtomicLong}，Gauge 读取缓存值；
 * 采集失败只记 debug 日志并保留上次值（初始为 -1 表示尚无数据），不阻塞业务与调度线程。
 * 各来源分别 try/catch，互不影响。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "yushou.monitoring.queue-metrics", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class QueueBacklogMetrics {

    /** 线程池队列任务数（标签 executor=task|sse|export）。 */
    public static final String EXECUTOR_QUEUE_SIZE = "yushou.executor.queue.size";
    /** 线程池队列容量（标签 executor）。 */
    public static final String EXECUTOR_QUEUE_CAPACITY = "yushou.executor.queue.capacity";
    /** 线程池活跃线程数（标签 executor）。 */
    public static final String EXECUTOR_ACTIVE_THREADS = "yushou.executor.active.threads";
    /** 飞书回调事件待处理数（webhook_event.status IN RECEIVED, PROCESSING）。 */
    public static final String WEBHOOK_EVENT_BACKLOG = "yushou.webhook.event.backlog";
    /** 飞书回调事件可重试失败数（webhook_event.status=FAILED 且 processed_at 为空）。 */
    public static final String WEBHOOK_EVENT_FAILED = "yushou.webhook.event.failed";
    /** 飞书回调消费组未 ACK 数（Redis Stream XPENDING）。 */
    public static final String WEBHOOK_STREAM_PENDING = "yushou.webhook.stream.pending";
    /** 飞书回调死信流长度（XLEN yushou:webhook:dead）。 */
    public static final String WEBHOOK_DEAD_LETTER = "yushou.webhook.dead.letter";
    /** 知识库重建任务 PENDING 数。 */
    public static final String KB_REINDEX_PENDING = "yushou.kb.reindex.pending";
    /** 知识库重建任务 RUNNING 数。 */
    public static final String KB_REINDEX_RUNNING = "yushou.kb.reindex.running";
    /** 导出任务 PENDING 数。 */
    public static final String EXPORT_TASK_PENDING = "yushou.export.task.pending";

    private static final long NO_DATA = -1L;

    private final StringRedisTemplate redisTemplate;
    private final WebhookEventMapper webhookEventMapper;
    private final KnowledgeBaseReindexJobMapper reindexJobMapper;
    private final ExportTaskMapper exportTaskMapper;

    private final AtomicLong webhookEventBacklog = new AtomicLong(NO_DATA);
    private final AtomicLong webhookEventFailed = new AtomicLong(NO_DATA);
    private final AtomicLong webhookStreamPending = new AtomicLong(NO_DATA);
    private final AtomicLong webhookDeadLetter = new AtomicLong(NO_DATA);
    private final AtomicLong kbReindexPending = new AtomicLong(NO_DATA);
    private final AtomicLong kbReindexRunning = new AtomicLong(NO_DATA);
    private final AtomicLong exportTaskPending = new AtomicLong(NO_DATA);

    public QueueBacklogMetrics(StringRedisTemplate redisTemplate,
                               WebhookEventMapper webhookEventMapper,
                               KnowledgeBaseReindexJobMapper reindexJobMapper,
                               ExportTaskMapper exportTaskMapper,
                               @Qualifier(AsyncConfig.TASK_EXECUTOR) ThreadPoolTaskExecutor taskExecutor,
                               @Qualifier(AsyncConfig.SSE_EXECUTOR) ThreadPoolTaskExecutor sseExecutor,
                               @Qualifier("exportExecutor") ThreadPoolTaskExecutor exportExecutor,
                               MeterRegistry meterRegistry) {
        this.redisTemplate = redisTemplate;
        this.webhookEventMapper = webhookEventMapper;
        this.reindexJobMapper = reindexJobMapper;
        this.exportTaskMapper = exportTaskMapper;
        registerExecutorMetrics(meterRegistry, "task", taskExecutor);
        registerExecutorMetrics(meterRegistry, "sse", sseExecutor);
        registerExecutorMetrics(meterRegistry, "export", exportExecutor);
        registerValueGauge(meterRegistry, WEBHOOK_EVENT_BACKLOG, webhookEventBacklog);
        registerValueGauge(meterRegistry, WEBHOOK_EVENT_FAILED, webhookEventFailed);
        registerValueGauge(meterRegistry, WEBHOOK_STREAM_PENDING, webhookStreamPending);
        registerValueGauge(meterRegistry, WEBHOOK_DEAD_LETTER, webhookDeadLetter);
        registerValueGauge(meterRegistry, KB_REINDEX_PENDING, kbReindexPending);
        registerValueGauge(meterRegistry, KB_REINDEX_RUNNING, kbReindexRunning);
        registerValueGauge(meterRegistry, EXPORT_TASK_PENDING, exportTaskPending);
    }

    private static void registerExecutorMetrics(MeterRegistry registry, String executor,
                                                 ThreadPoolTaskExecutor taskExecutor) {
        Gauge.builder(EXECUTOR_QUEUE_SIZE, taskExecutor, ThreadPoolTaskExecutor::getQueueSize)
                .tags("executor", executor).strongReference(true).register(registry);
        Gauge.builder(EXECUTOR_QUEUE_CAPACITY, taskExecutor, ThreadPoolTaskExecutor::getQueueCapacity)
                .tags("executor", executor).strongReference(true).register(registry);
        Gauge.builder(EXECUTOR_ACTIVE_THREADS, taskExecutor, ThreadPoolTaskExecutor::getActiveCount)
                .tags("executor", executor).strongReference(true).register(registry);
    }

    private static void registerValueGauge(MeterRegistry registry, String name, AtomicLong holder) {
        Gauge.builder(name, holder, AtomicLong::get).strongReference(true).register(registry);
    }

    /** 定时刷新外部队列指标（默认 30s；间隔可用 yushou.monitoring.queue-metrics.refresh-interval-ms 调整）。 */
    @Scheduled(fixedDelayString = "${yushou.monitoring.queue-metrics.refresh-interval-ms:30000}")
    public void refresh() {
        collectWebhookStream();
        collectWebhookEvents();
        collectReindexJobs();
        collectExportTasks();
    }

    /** Redis：消费组待确认（XPENDING）与死信流长度。 */
    public void collectWebhookStream() {
        try {
            StreamOperations<String, Object, Object> ops = redisTemplate.opsForStream();
            Long dead = ops.size(FeishuWebhookQueue.DEAD_LETTER_STREAM);
            if (dead != null) {
                webhookDeadLetter.set(Math.max(0L, dead));
            }
            try {
                PendingMessagesSummary pending = ops.pending(FeishuWebhookQueue.STREAM_KEY,
                        FeishuWebhookStreamConsumer.CONSUMER_GROUP);
                if (pending != null) {
                    webhookStreamPending.set(Math.max(0L, pending.getTotalPendingMessages()));
                }
            } catch (RuntimeException e) {
                // 消费组尚未建立（尚无事件入队）或键不存在时报 NOGROUP，保留上次值
                log.debug("read webhook pending failed: {}", e.getClass().getSimpleName());
            }
        } catch (RuntimeException e) {
            log.debug("collect webhook stream metrics failed: {}", e.getClass().getSimpleName());
        }
    }

    /** DB：webhook_event 待处理（RECEIVED/PROCESSING）与可重试失败（FAILED 且未终态）。 */
    public void collectWebhookEvents() {
        try {
            Long backlog = webhookEventMapper.selectCount(Wrappers.<WebhookEvent>lambdaQuery()
                    .in(WebhookEvent::getStatus, Arrays.asList("RECEIVED", "PROCESSING")));
            if (backlog != null) {
                webhookEventBacklog.set(Math.max(0L, backlog));
            }
        } catch (RuntimeException e) {
            log.debug("collect webhook event backlog failed: {}", e.getClass().getSimpleName());
        }
        try {
            Long failed = webhookEventMapper.selectCount(Wrappers.<WebhookEvent>lambdaQuery()
                    .eq(WebhookEvent::getStatus, "FAILED")
                    .isNull(WebhookEvent::getProcessedAt));
            if (failed != null) {
                webhookEventFailed.set(Math.max(0L, failed));
            }
        } catch (RuntimeException e) {
            log.debug("collect webhook event failed count error: {}", e.getClass().getSimpleName());
        }
    }

    /** DB：知识库重建任务 PENDING / RUNNING。 */
    public void collectReindexJobs() {
        try {
            Long pending = reindexJobMapper.selectCount(Wrappers.<KnowledgeBaseReindexJob>lambdaQuery()
                    .eq(KnowledgeBaseReindexJob::getStatus, "PENDING"));
            if (pending != null) {
                kbReindexPending.set(Math.max(0L, pending));
            }
            Long running = reindexJobMapper.selectCount(Wrappers.<KnowledgeBaseReindexJob>lambdaQuery()
                    .eq(KnowledgeBaseReindexJob::getStatus, "RUNNING"));
            if (running != null) {
                kbReindexRunning.set(Math.max(0L, running));
            }
        } catch (RuntimeException e) {
            log.debug("collect kb reindex metrics failed: {}", e.getClass().getSimpleName());
        }
    }

    /** DB：导出任务 PENDING。 */
    public void collectExportTasks() {
        try {
            Long pending = exportTaskMapper.selectCount(Wrappers.<ExportTask>lambdaQuery()
                    .eq(ExportTask::getStatus, "PENDING"));
            if (pending != null) {
                exportTaskPending.set(Math.max(0L, pending));
            }
        } catch (RuntimeException e) {
            log.debug("collect export task metrics failed: {}", e.getClass().getSimpleName());
        }
    }
}
