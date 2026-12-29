package com.yushou.api.knowledge.worker;

import com.yushou.api.config.AsyncConfig;
import com.yushou.api.knowledge.service.KbIndexService;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.model.entity.KnowledgeBaseReindexJob;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.KnowledgeBaseReindexJobMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * 7.9 重建索引异步执行器（接口文档 V1.3：创建任务后接口立即返回 202/PENDING）。
 *
 * <p>轮询 {@code knowledge_base_reindex_job} 中 PENDING 的任务：原子认领（PENDING → RUNNING）后
 * 在独立事务内写新版本切片、成功后原子切换 index_version 并清理旧切片；执行期间 indexVersion
 * 保持不变，检索继续使用旧索引。失败时回滚切片写入，任务置 FAILED 并记录 errorMessage，
 * indexStatus 回落 READY（旧索引仍可用）。</p>
 *
 * <p>任务停留在 PENDING/RUNNING 期间，同一知识库再次触发重建会命中 countActive 检查返回 409/A0430。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "yushou.kb.reindex", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class KbReindexJobWorker {

    static final int BATCH_SIZE = 10;
    private static final int ERROR_MESSAGE_MAX_LENGTH = 500;

    private final KnowledgeBaseReindexJobMapper reindexJobMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KnowledgeBaseDocumentMapper linkMapper;
    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final KbIndexService indexService;
    private final Executor taskExecutor;
    private final TransactionOperations txOps;

    @Autowired
    public KbReindexJobWorker(KnowledgeBaseReindexJobMapper reindexJobMapper,
                              KnowledgeBaseMapper kbMapper,
                              KnowledgeBaseDocumentMapper linkMapper,
                              DocumentMapper documentMapper,
                              DocumentChunkMapper chunkMapper,
                              KbIndexService indexService,
                              @Qualifier(AsyncConfig.TASK_EXECUTOR) Executor taskExecutor,
                              PlatformTransactionManager txManager) {
        this(reindexJobMapper, kbMapper, linkMapper, documentMapper, chunkMapper, indexService,
                taskExecutor, new TransactionTemplate(txManager));
    }

    /** 测试用：直接注入执行器与事务操作（可用 Runnable::run 与 TransactionOperations.withoutTransaction()） */
    KbReindexJobWorker(KnowledgeBaseReindexJobMapper reindexJobMapper,
                       KnowledgeBaseMapper kbMapper,
                       KnowledgeBaseDocumentMapper linkMapper,
                       DocumentMapper documentMapper,
                       DocumentChunkMapper chunkMapper,
                       KbIndexService indexService,
                       Executor taskExecutor,
                       TransactionOperations txOps) {
        this.reindexJobMapper = reindexJobMapper;
        this.kbMapper = kbMapper;
        this.linkMapper = linkMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.indexService = indexService;
        this.taskExecutor = taskExecutor;
        this.txOps = txOps;
    }

    @Scheduled(fixedDelayString = "${yushou.kb.reindex.poll-interval-ms:1000}")
    public void poll() {
        List<KnowledgeBaseReindexJob> pending;
        try {
            pending = reindexJobMapper.selectPending(BATCH_SIZE);
        } catch (Exception e) {
            log.error("poll pending kb reindex jobs failed", e);
            return;
        }
        if (pending == null) {
            return;
        }
        for (KnowledgeBaseReindexJob job : pending) {
            runOne(job);
        }
    }

    /** 认领一个 PENDING 任务并提交业务线程池执行（claim 失败则跳过，避免多实例重复执行）。 */
    public void runOne(KnowledgeBaseReindexJob job) {
        if (job == null || job.getId() == null) {
            return;
        }
        if (reindexJobMapper.claim(job.getId(), OffsetDateTime.now(ZoneOffset.UTC)) == 0) {
            return;
        }
        Runnable task = () -> execute(job);
        try {
            // 重建可能耗时较长，提交到业务线程池执行，避免阻塞 Spring 调度线程（飞书 webhook 消费也在用）
            taskExecutor.execute(task);
        } catch (Exception e) {
            log.error("submit kb reindex job failed jobId={}", job.getId(), e);
            task.run();
        }
    }

    private void execute(KnowledgeBaseReindexJob job) {
        try {
            txOps.executeWithoutResult(status -> rebuild(job));
        } catch (Exception e) {
            log.error("kb reindex job failed jobId={} kbId={}", job.getId(), job.getKbId(), e);
            markFailed(job, e);
        }
    }

    private void rebuild(KnowledgeBaseReindexJob job) {
        long tenantId = job.getTenantId();
        long kbId = job.getKbId();
        int toVersion = job.getToIndexVersion() == null ? 0 : job.getToIndexVersion();
        KnowledgeBase kb = kbMapper.selectActive(kbId, tenantId);
        if (kb == null) {
            throw new IllegalStateException("knowledge base not found: " + kbId);
        }
        // B1：目标模型优先（模型迁移），未携带则沿用 kb 当前活跃模型（常规重建）。
        // 新版本切片全部用该模型嵌入；成功前 kb.embeddingModel 不变，检索仍按旧模型嵌入查询。
        String model = org.springframework.util.StringUtils.hasText(job.getTargetEmbeddingModel())
                ? job.getTargetEmbeddingModel()
                : (org.springframework.util.StringUtils.hasText(kb.getEmbeddingModel())
                        ? kb.getEmbeddingModel() : com.yushou.api.knowledge.service.EmbeddingService.LOCAL_HASH_MODEL);
        // 清理目标版本可能残留的切片（上次失败回滚/重试残渣），保证任务可重入
        chunkMapper.deleteByKbVersion(tenantId, kbId, toVersion);
        int processed = 0;
        List<Long> docIds = linkMapper.selectDocumentIds(tenantId, kbId);
        if (docIds != null) {
            for (Long docId : docIds) {
                if (docId == null) {
                    continue;
                }
                Document doc = documentMapper.selectActive(docId, tenantId);
                if (doc == null) {
                    continue;
                }
                indexService.insertChunks(kb, doc, toVersion, model);
                processed++;
            }
        }
        chunkMapper.deleteByKbExceptVersion(tenantId, kbId, toVersion);
        linkMapper.refreshIndexedCounts(tenantId, kbId, toVersion);
        int docs = Math.toIntExact(linkMapper.countActiveDocuments(tenantId, kbId));
        int chunks = Math.toIntExact(chunkMapper.countByKb(tenantId, kbId, toVersion));
        kbMapper.updateCounters(kbId, tenantId, docs, chunks);
        // B1：模型标识与 index_version 同事务原子切换——此后检索按新模型嵌入查询，
        // 任何时刻查询向量与切片向量同模型；失败路径（markFailed）不触碰模型标识。
        kbMapper.updateEmbeddingModel(kbId, tenantId, model);
        kbMapper.updateIndexState(kbId, tenantId, "READY", toVersion,
                OffsetDateTime.now(ZoneOffset.UTC), "");
        reindexJobMapper.finish(job.getId(), "SUCCEEDED", processed, "",
                OffsetDateTime.now(ZoneOffset.UTC));
    }

    private void markFailed(KnowledgeBaseReindexJob job, Exception error) {
        String message = errorMessage(error);
        int fromVersion = job.getFromIndexVersion() == null ? 0 : job.getFromIndexVersion();
        try {
            txOps.executeWithoutResult(status -> {
                reindexJobMapper.finish(job.getId(), "FAILED", 0, message,
                        OffsetDateTime.now(ZoneOffset.UTC));
                // 失败保留旧索引版本：indexStatus 回落 READY（旧索引继续提供服务）并记录失败原因
                kbMapper.updateIndexState(job.getKbId(), job.getTenantId(), "READY",
                        fromVersion, null, message);
            });
        } catch (Exception e) {
            log.error("mark kb reindex job failed error jobId={}", job.getId(), e);
        }
    }

    private static String errorMessage(Exception error) {
        String msg = error.getMessage();
        if (msg == null || msg.isBlank()) {
            msg = error.getClass().getSimpleName();
        }
        return msg.length() > ERROR_MESSAGE_MAX_LENGTH ? msg.substring(0, ERROR_MESSAGE_MAX_LENGTH) : msg;
    }
}
