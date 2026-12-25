package com.yushou.api.document.service.impl;

import com.yushou.api.document.exception.DocumentParseException;
import com.yushou.api.document.parser.DocumentParsePipeline;
import com.yushou.api.document.service.DocumentParseService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.document.model.ParseModels.ParseOutcome;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.api.storage.service.FileStorageService;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.api.knowledge.service.KbIndexService;
import com.yushou.api.task.service.TaskExecutionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 文档解析异步执行器（8.1 上传后的 PARSE 步骤）：
 *  - 从 MinIO 读取原文件 → DocumentParsePipeline 解析 → 回写 document.parse_*；
 *  - 解析成功后，对文档已关联的知识库自动切片/向量化（清理旧切片→写入新切片→刷新计数）；
 *  - 解析失败写入 parse_error（{errorCode,errorMessage,userTip}），任务/步骤置 FAILED。
 */
@Service
public class DocumentParseServiceImpl implements DocumentParseService {

    private static final Logger log = LoggerFactory.getLogger(DocumentParseServiceImpl.class);

    private final DocumentMapper documentMapper;
    private final FileObjectMapper fileObjectMapper;
    private final FileStorageService fileStorage;
    private final DocumentParsePipeline pipeline;
    private final KnowledgeBaseDocumentMapper linkMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final DocumentChunkMapper chunkMapper;
    private final KbIndexService indexService;
    private final TaskExecutionService taskExecution;
    private final ObjectMapper objectMapper;

    public DocumentParseServiceImpl(DocumentMapper documentMapper,
                                FileObjectMapper fileObjectMapper,
                                FileStorageService fileStorage,
                                DocumentParsePipeline pipeline,
                                KnowledgeBaseDocumentMapper linkMapper,
                                KnowledgeBaseMapper kbMapper,
                                DocumentChunkMapper chunkMapper,
                                KbIndexService indexService,
                                TaskExecutionService taskExecution,
                                ObjectMapper objectMapper) {
        this.documentMapper = documentMapper;
        this.fileObjectMapper = fileObjectMapper;
        this.fileStorage = fileStorage;
        this.pipeline = pipeline;
        this.linkMapper = linkMapper;
        this.kbMapper = kbMapper;
        this.chunkMapper = chunkMapper;
        this.indexService = indexService;
        this.taskExecution = taskExecution;
        this.objectMapper = objectMapper;
    }

    @Override
    public void runParse(long taskId, long stepId, long documentId, long tenantId, long userId, String traceId) {
        if (StringUtils.hasText(traceId)) {
            MDC.put("traceId", traceId);
        }
        long startNanos = System.nanoTime();
        try {
            taskExecution.markPlanning(taskId, tenantId, 5);
            taskExecution.markRunning(taskId, tenantId, 15, "PARSE");
            taskExecution.startStep(tenantId, taskId, stepId, "PARSE", "DOCUMENT_PARSER");

            Document doc = documentMapper.selectActive(documentId, tenantId);
            if (doc == null) {
                fail(taskId, stepId, documentId, tenantId, "B0321", "document not found",
                        "文档不存在或已删除。", startNanos);
                return;
            }
            FileObject file = doc.getFileId() == null ? null
                    : fileObjectMapper.selectActive(doc.getFileId(), tenantId);
            if (file == null || !StringUtils.hasText(file.getObjectKey())) {
                fail(taskId, stepId, documentId, tenantId, "B0321", "file object not found",
                        "文件处理失败，请重新上传。", startNanos);
                return;
            }

            ParseOutcome outcome;
            try (InputStream in = fileStorage.get(file.getObjectKey())) {
                outcome = pipeline.parse(doc.getFileType(), in);
            }
            String blocksJson = objectMapper.writeValueAsString(outcome.blocks());
            String warningsJson = objectMapper.writeValueAsString(outcome.warnings());
            documentMapper.updateParseSuccess(documentId, tenantId, blocksJson, warningsJson,
                    outcome.parserVersion(), outcome.ocrUsed(), outcome.pageCount(),
                    outcome.elapsedMs(), OffsetDateTime.now(ZoneOffset.UTC));

            int chunks = indexIntoLinkedKbs(documentId, tenantId);
            String summary = "文档解析完成：" + outcome.pageCount() + " 页，" + outcome.blocks().size()
                    + " 个结构块" + (outcome.ocrUsed() ? "（含 OCR 低置信度提示）" : "")
                    + (chunks > 0 ? "，生成 " + chunks + " 个切片" : "");
            Map<String, Object> refs = new LinkedHashMap<>();
            refs.put("documentId", String.valueOf(documentId));
            refs.put("parseStatus", "PARSED");
            refs.put("pageCount", outcome.pageCount());
            refs.put("blockCount", outcome.blocks().size());
            refs.put("ocrUsed", outcome.ocrUsed());
            refs.put("chunkCount", chunks);
            taskExecution.completeStep(tenantId, taskId, stepId, "PARSE", "DOCUMENT_PARSER",
                    truncate(summary, 500));
            taskExecution.completeTask(taskId, tenantId, summary, refs);
        } catch (DocumentParseException e) {
            log.warn("document parse failed, taskId={}, documentId={}, message={}", taskId, documentId, e.getMessage());
            fail(taskId, stepId, documentId, tenantId, "B0321", e.getMessage(),
                    "文档解析失败，请确认文件未损坏后重新上传。", startNanos);
        } catch (Exception e) {
            log.error("document parse unexpected error, taskId={}, documentId={}", taskId, documentId, e);
            fail(taskId, stepId, documentId, tenantId, "B0001", "document parse failed: " + safeMessage(e),
                    "文档解析失败，请稍后重试。", startNanos);
        } finally {
            MDC.remove("traceId");
        }
    }

    /** 解析成功后重建所有关联知识库下的切片；返回文档级切片总数 */
    private int indexIntoLinkedKbs(long documentId, long tenantId) {
        Document doc = documentMapper.selectActive(documentId, tenantId);
        if (doc == null) {
            return 0;
        }
        List<Long> kbIds = linkMapper.selectActiveKbIdsByDocument(tenantId, documentId);
        if (kbIds.isEmpty()) {
            return 0;
        }
        boolean anyIndexed = false;
        boolean anyFailed = false;
        for (Long kbId : kbIds) {
            KnowledgeBase kb = kbMapper.selectActive(kbId, tenantId);
            if (kb == null) {
                continue;
            }
            try {
                chunkMapper.deleteByKbDocument(tenantId, kbId, documentId);
                int version = kb.getIndexVersion() == null ? 0 : kb.getIndexVersion();
                int count = indexService.insertChunks(kb, doc, version);
                linkMapper.updateIndexState(tenantId, kbId, documentId, "INDEXED", count);
                indexService.refreshCounters(kb);
                anyIndexed = true;
            } catch (Exception e) {
                anyFailed = true;
                log.error("index document into kb failed, documentId={}, kbId={}", documentId, kbId, e);
                try {
                    linkMapper.updateIndexState(tenantId, kbId, documentId, "FAILED", 0);
                } catch (Exception ignored) {
                    // 状态回写失败不覆盖原始异常
                }
            }
        }
        long totalChunks = chunkMapper.countByDocument(tenantId, documentId);
        String status = anyIndexed ? "INDEXED" : (anyFailed ? "FAILED" : "NOT_INDEXED");
        documentMapper.updateIndexSummary(documentId, tenantId, status, Math.toIntExact(totalChunks));
        return Math.toIntExact(totalChunks);
    }

    private void fail(long taskId, long stepId, long documentId, long tenantId,
                      String errorCode, String errorMessage, String userTip, long startNanos) {
        long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        String message = truncate(errorMessage == null ? "" : errorMessage, 300);
        try {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("errorCode", errorCode);
            error.put("errorMessage", message);
            error.put("userTip", userTip);
            documentMapper.updateParseFailed(documentId, tenantId, objectMapper.writeValueAsString(error),
                    DocumentParsePipeline.PARSER_VERSION, elapsedMs);
            for (Long kbId : linkMapper.selectActiveKbIdsByDocument(tenantId, documentId)) {
                linkMapper.updateIndexState(tenantId, kbId, documentId, "FAILED", 0);
            }
            documentMapper.updateIndexSummary(documentId, tenantId, "FAILED", 0);
        } catch (Exception e) {
            log.warn("update document parse failure state failed, documentId={}", documentId, e);
        }
        try {
            taskExecution.failStep(tenantId, taskId, stepId, "PARSE", "DOCUMENT_PARSER",
                    truncate(message, 500), errorCode, message);
            taskExecution.failTask(taskId, tenantId, errorCode, message, userTip, true);
        } catch (Exception e) {
            log.warn("update parse task failure state failed, taskId={}", taskId, e);
        }
    }

    private static String safeMessage(Exception e) {
        String msg = e.getMessage();
        if (msg == null) {
            return e.getClass().getSimpleName();
        }
        return msg.length() > 300 ? msg.substring(0, 300) : msg;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
