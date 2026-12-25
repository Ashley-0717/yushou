package com.yushou.api.confirmation.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.confirmation.service.ConfirmationExecutionService;
import com.yushou.model.entity.Confirmation;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.api.config.AsyncConfig;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.api.knowledge.service.KbIndexService;
import com.yushou.model.entity.Task;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.util.TimeFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 确认单执行器：决策 APPROVE/MODIFY 后由后台线程执行外部写操作并回写确认单。
 * 当前已接入 DOCUMENT_DELETE（逻辑删除文档、清理切片与知识库关联并重算计数）；
 * 其余外部写类型（日程/待办/纪要分发等）待对应章节接入后在此扩展，暂以 FAILED 保留草稿。
 */
@Service
public class ConfirmationExecutionServiceImpl implements ConfirmationExecutionService {

    private static final Logger log = LoggerFactory.getLogger(ConfirmationExecutionServiceImpl.class);

    private final ConfirmationMapper confirmationMapper;
    private final TaskMapper taskMapper;
    private final TaskStepMapper stepMapper;
    private final TaskExecutionService taskExecution;
    private final DocumentMapper documentMapper;
    private final KnowledgeBaseDocumentMapper linkMapper;
    private final DocumentChunkMapper chunkMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KbIndexService indexService;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor taskExecutor;

    public ConfirmationExecutionServiceImpl(ConfirmationMapper confirmationMapper,
                                        TaskMapper taskMapper,
                                        TaskStepMapper stepMapper,
                                        TaskExecutionService taskExecution,
                                        DocumentMapper documentMapper,
                                        KnowledgeBaseDocumentMapper linkMapper,
                                        DocumentChunkMapper chunkMapper,
                                        KnowledgeBaseMapper kbMapper,
                                        KbIndexService indexService,
                                        AuditService audit,
                                        ObjectMapper objectMapper,
                                        @Qualifier(AsyncConfig.TASK_EXECUTOR) ThreadPoolTaskExecutor taskExecutor) {
        this.confirmationMapper = confirmationMapper;
        this.taskMapper = taskMapper;
        this.stepMapper = stepMapper;
        this.taskExecution = taskExecution;
        this.documentMapper = documentMapper;
        this.linkMapper = linkMapper;
        this.chunkMapper = chunkMapper;
        this.kbMapper = kbMapper;
        this.indexService = indexService;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.taskExecutor = taskExecutor;
    }

    @Override
    public void executeAsync(long confirmationId, long tenantId, String traceId) {
        try {
            taskExecutor.execute(() -> {
                if (StringUtils.hasText(traceId)) {
                    MDC.put("traceId", traceId);
                }
                try {
                    execute(confirmationId, tenantId);
                } catch (Exception e) {
                    log.error("confirmation execution error, confirmationId={}", confirmationId, e);
                } finally {
                    MDC.remove("traceId");
                }
            });
        } catch (Exception e) {
            log.error("submit confirmation execution failed, confirmationId={}", confirmationId, e);
        }
    }

    private void execute(long confirmationId, long tenantId) {
        Confirmation record = confirmationMapper.selectCenterById(confirmationId, tenantId);
        if (record == null || !"EXECUTING".equals(record.getStatus())) {
            return;
        }
        Map<String, Object> payload = parseMap(record.getPayload());
        ExecutionOutcome outcome;
        try {
            outcome = switch (record.getConfirmationType()) {
                case "DOCUMENT_DELETE" -> executeDocumentDelete(record, payload);
                default -> ExecutionOutcome.fail("C0201", "external execution is not configured for "
                        + record.getConfirmationType(), "外部系统尚未接入，确认单未能执行。");
            };
        } catch (Exception e) {
            log.warn("confirmation execution failed, confirmationId={}", confirmationId, e);
            outcome = ExecutionOutcome.fail("B0001",
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
                    "执行失败，请稍后重试。");
        }
        Map<String, Object> result = new LinkedHashMap<>(outcome.result());
        result.put("executedAt", TimeFormat.gmt(OffsetDateTime.now(ZoneOffset.UTC)));
        String resultJson = toJson(result);
        int updated = confirmationMapper.finishExecution(confirmationId, tenantId,
                outcome.success() ? "EXECUTED" : "FAILED", resultJson);
        if (updated == 0) {
            log.warn("confirmation status changed before execution result write, id={}", confirmationId);
            return;
        }
        handleTask(record, outcome, result);
        audit.recordOutcome(null, tenantId, record.getRequestedBy() == null ? 0L : record.getRequestedBy(),
                "CONFIRMATION_EXECUTE", "CONFIRMATION", String.valueOf(confirmationId),
                record.getConfirmationType() + ":" + record.getTitle(),
                outcome.success(), outcome.errorCode(), outcome.errorMessage(),
                record.getTaskId(), record.getRequestedBy(), OffsetDateTime.now(ZoneOffset.UTC));
    }

    private ExecutionOutcome executeDocumentDelete(Confirmation record, Map<String, Object> payload) {
        Long documentId = parseLong(payload.get("documentId"));
        if (documentId == null || documentId <= 0) {
            return ExecutionOutcome.fail("A0402", "payload.documentId is missing or invalid", "确认单内容不完整，无法删除文档。");
        }
        long tenantId = record.getTenantId() == null ? 0L : record.getTenantId();
        Document doc = documentMapper.selectAny(documentId, tenantId);
        if (doc == null) {
            return ExecutionOutcome.fail("A0420", "document not found: " + documentId, "文档不存在或已被删除。");
        }
        if (doc.getDeletedAt() != null) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("documentId", String.valueOf(documentId));
            result.put("deleted", true);
            result.put("alreadyDeleted", true);
            return ExecutionOutcome.ok(result);
        }
        List<Long> kbIds = linkMapper.selectActiveKbIdsByDocument(tenantId, documentId);
        List<String> kbIdTexts = new ArrayList<>();
        for (Long kbId : kbIds) {
            if (kbId == null) {
                continue;
            }
            kbIdTexts.add(String.valueOf(kbId));
            chunkMapper.deleteByKbDocument(tenantId, kbId, documentId);
            linkMapper.deleteLink(tenantId, kbId, documentId);
            KnowledgeBase kb = kbMapper.selectActive(kbId, tenantId);
            if (kb != null) {
                indexService.refreshCounters(kb);
            }
        }
        documentMapper.softDelete(documentId, tenantId);
        audit.record(null, tenantId, record.getRequestedBy() == null ? 0L : record.getRequestedBy(),
                "DOCUMENT_DELETE", "DOCUMENT", String.valueOf(documentId),
                "confirmation:" + record.getId(), record.getTaskId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("documentId", String.valueOf(documentId));
        result.put("deleted", true);
        result.put("kbIds", kbIdTexts);
        return ExecutionOutcome.ok(result);
    }

    private void handleTask(Confirmation record, ExecutionOutcome outcome, Map<String, Object> result) {
        if (record.getTaskId() == null) {
            return;
        }
        Task task = taskMapper.selectTaskById(record.getTaskId(), record.getTenantId());
        if (task == null || SetOfTerminal.contains(task.getStatus())) {
            return;
        }
        if (outcome.success()) {
            stepMapper.finishByConfirmationSuccess(record.getTenantId(), record.getId(),
                    truncate("确认单已执行：" + nullToEmpty(record.getTitle()), 500));
            Map<String, Object> refs = parseMap(task.getOutputRefs());
            refs.put("confirmationId", String.valueOf(record.getId()));
            refs.putAll(result);
            taskExecution.completeTask(record.getTaskId(), record.getTenantId(),
                    truncate("确认已执行：" + nullToEmpty(record.getTitle()), 5000), refs);
        } else {
            stepMapper.failByConfirmation(record.getTenantId(), record.getId(),
                    outcome.errorCode(), truncate(outcome.errorMessage(), 500));
            stepMapper.skipPendingSteps(record.getTaskId(), record.getTenantId());
            taskExecution.failTask(record.getTaskId(), record.getTenantId(),
                    outcome.errorCode(), outcome.errorMessage(), outcome.userTip(), true);
        }
    }

    private static final java.util.Set<String> SetOfTerminal = java.util.Set.of("SUCCEEDED", "FAILED", "CANCELLED");

    private Long parseLong(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Map<String, Object> parseMap(String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json,
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
            return map == null ? new LinkedHashMap<>() : map;
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json serialize failed", e);
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private record ExecutionOutcome(boolean success, String errorCode, String errorMessage,
                                    String userTip, Map<String, Object> result) {
        static ExecutionOutcome ok(Map<String, Object> result) {
            return new ExecutionOutcome(true, "", "", "", result == null ? Map.of() : result);
        }

        static ExecutionOutcome fail(String errorCode, String errorMessage, String userTip) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", false);
            result.put("errorCode", errorCode);
            result.put("errorMessage", errorMessage);
            result.put("userTip", userTip);
            return new ExecutionOutcome(false, errorCode, errorMessage, userTip, result);
        }
    }
}
