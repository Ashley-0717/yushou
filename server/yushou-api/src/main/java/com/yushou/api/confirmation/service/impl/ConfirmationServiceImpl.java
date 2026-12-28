package com.yushou.api.confirmation.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.auth.service.DataScopeService;
import com.yushou.api.auth.service.EffectiveDataScope;
import com.yushou.api.confirmation.service.ConfirmationExecutionService;
import com.yushou.api.confirmation.service.ConfirmationService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageResult;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.TraceContext;
import com.yushou.common.exception.BizException;
import com.yushou.api.confirmation.dto.ConfirmationSummaryView;
import com.yushou.api.confirmation.dto.ConfirmationView;
import com.yushou.api.confirmation.dto.DecisionRequest;
import com.yushou.model.entity.Confirmation;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.support.KbIds;
import com.yushou.model.entity.Task;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.util.TimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 第十三章 13.9 待确认列表、13.10 确认单详情、13.11 提交确认决策。
 */
@Service
public class ConfirmationServiceImpl implements ConfirmationService {

    private static final Set<String> STATUSES = Set.of(
            "PENDING", "EXECUTING", "EXECUTED", "REJECTED", "FAILED", "EXPIRED", "CANCELLED");
    private static final Set<String> TYPES = Set.of(
            "CALENDAR_CREATE", "CALENDAR_UPDATE", "CALENDAR_DELETE", "WORK_ITEM_SYNC",
            "MINUTES_DISTRIBUTE", "MESSAGE_SEND", "DOCUMENT_DELETE", "APPROVAL_SUBMIT", "CALENDAR_INVITE");
    private static final Set<String> DECISIONS = Set.of("APPROVE", "REJECT", "MODIFY");
    private static final Set<String> TERMINAL_TASK_STATUSES = Set.of("SUCCEEDED", "FAILED", "CANCELLED");
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_COMMENT = 500;

    private final ConfirmationMapper confirmationMapper;
    private final TaskMapper taskMapper;
    private final TaskStepMapper stepMapper;
    private final TaskExecutionService taskExecution;
    private final ConfirmationExecutionService executionService;
    private final KbAccessService kbAccess;
    private final AuditService audit;
    private final DataScopeService dataScopeService;
    private final ObjectMapper objectMapper;

    public ConfirmationServiceImpl(ConfirmationMapper confirmationMapper,
                               TaskMapper taskMapper,
                               TaskStepMapper stepMapper,
                               TaskExecutionService taskExecution,
                               ConfirmationExecutionService executionService,
                               KbAccessService kbAccess,
                               AuditService audit,
                               DataScopeService dataScopeService,
                               ObjectMapper objectMapper) {
        this.confirmationMapper = confirmationMapper;
        this.taskMapper = taskMapper;
        this.stepMapper = stepMapper;
        this.taskExecution = taskExecution;
        this.executionService = executionService;
        this.kbAccess = kbAccess;
        this.audit = audit;
        this.dataScopeService = dataScopeService;
        this.objectMapper = objectMapper;
    }

    // ================================================================== 13.9 待确认列表

    @Override
    public PageResult<ConfirmationSummaryView> list(List<String> statusRaw, String confirmationTypeRaw,
                                                    String assigneeScopeRaw, Integer pageNum, Integer pageSize,
                                                    String sortByRaw, String sortOrderRaw) {
        UserPrincipal user = kbAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        expireOverdue(tenantId);

        boolean createdScope = false;
        if (StringUtils.hasText(assigneeScopeRaw)) {
            String scope = assigneeScopeRaw.trim().toLowerCase(Locale.ROOT);
            if ("created".equals(scope)) {
                createdScope = true;
            } else if (!"assignee".equals(scope)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid assigneeScope: " + assigneeScopeRaw);
            }
        }
        List<String> statuses = normalizeStatuses(statusRaw);
        String confirmationType = null;
        if (StringUtils.hasText(confirmationTypeRaw)) {
            confirmationType = confirmationTypeRaw.trim().toUpperCase(Locale.ROOT);
            if (!TYPES.contains(confirmationType)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid confirmationType: " + confirmationTypeRaw);
            }
        }
        String sortBy = StringUtils.hasText(sortByRaw) ? sortByRaw.trim() : "expiresAt";
        if (!Set.of("expiresAt", "createdAt").contains(sortBy)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "unsupported sortBy: " + sortByRaw);
        }
        String sortOrder = StringUtils.hasText(sortOrderRaw) ? sortOrderRaw.trim().toUpperCase(Locale.ROOT) : "ASC";
        if (!"ASC".equals(sortOrder) && !"DESC".equals(sortOrder)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid sortOrder: " + sortOrderRaw);
        }
        int page = pageNum == null || pageNum < 1 ? 1 : pageNum;
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "pageSize must be between 1 and 100");
        }
        long total = confirmationMapper.countList(tenantId, userId, createdScope, statuses, confirmationType);
        if (total == 0) {
            return PageResult.empty(page, size);
        }
        long pages = (total + size - 1) / size;
        if (page > pages) {
            page = (int) pages;
        }
        long offset = (long) (page - 1) * size;
        List<Confirmation> rows = confirmationMapper.selectCenterList(tenantId, userId, createdScope, statuses,
                confirmationType, sortBy, sortOrder, size, offset);
        List<ConfirmationSummaryView> list = new ArrayList<>(rows.size());
        for (Confirmation row : rows) {
            list.add(toSummary(row));
        }
        return PageResult.of(page, size, total, list);
    }

    // ================================================================== 13.10 确认单详情

    @Override
    public ConfirmationView detail(String confirmationIdRaw) {
        UserPrincipal user = kbAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long confirmationId = parseId(confirmationIdRaw, "confirmationId");
        Confirmation record = confirmationMapper.selectCenterById(confirmationId, tenantId);
        if (record == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "confirmation not found: " + confirmationId);
        }
        requireDecisionAccess(record, user, tenantId, userId);
        expireOverdue(tenantId);
        record = confirmationMapper.selectCenterById(confirmationId, tenantId);
        if (record == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "confirmation not found: " + confirmationId);
        }
        return toView(record);
    }

    // ================================================================== 13.11 提交确认决策

    @Override
    public ConfirmationView decide(String confirmationIdRaw, DecisionRequest request) {
        UserPrincipal user = kbAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long confirmationId = parseId(confirmationIdRaw, "confirmationId");
        Confirmation record = confirmationMapper.selectCenterById(confirmationId, tenantId);
        if (record == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "confirmation not found: " + confirmationId);
        }
        requireDecisionAccess(record, user, tenantId, userId);

        if (request == null || !StringUtils.hasText(request.decision())) {
            throw new BizException(ErrorCode.PARAM_MISSING, "decision is required");
        }
        String decision = request.decision().trim().toUpperCase(Locale.ROOT);
        if (!DECISIONS.contains(decision)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid decision: " + request.decision());
        }
        String comment = request.comment() == null ? "" : request.comment().trim();
        if (comment.length() > MAX_COMMENT) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "comment must be at most 500 characters");
        }
        if (request.version() == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "version is required");
        }
        if (request.version() < 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid version: " + request.version());
        }
        if ("MODIFY".equals(decision) && request.modifiedPayload() == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "modifiedPayload is required when decision is MODIFY");
        }

        expireOverdue(tenantId);
        record = confirmationMapper.selectCenterById(confirmationId, tenantId);
        if (record == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "confirmation not found: " + confirmationId);
        }
        if (record.getExpiresAt() != null && record.getExpiresAt().isBefore(OffsetDateTime.now(ZoneOffset.UTC))
                && "PENDING".equals(record.getStatus())) {
            expireOne(record);
            throw new BizException(ErrorCode.STATE_CONFLICT, "confirmation has expired");
        }
        if (!"PENDING".equals(record.getStatus())) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "confirmation is not pending: " + record.getStatus());
        }
        int currentVersion = record.getVersion() == null ? 0 : record.getVersion();
        if (currentVersion != request.version()) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "confirmation version conflict, current=" + currentVersion);
        }
        Task task = record.getTaskId() == null ? null : taskMapper.selectTaskById(record.getTaskId(), tenantId);
        if (task != null) {
            if (Boolean.TRUE.equals(task.getTakenOverFlag())) {
                throw new BizException(ErrorCode.STATE_CONFLICT, "task has been taken over by a human");
            }
            if (Set.of("PAUSED", "FAILED", "CANCELLED", "SUCCEEDED").contains(task.getStatus())) {
                throw new BizException(ErrorCode.STATE_CONFLICT, "task status does not allow confirmation decision: "
                        + task.getStatus());
            }
        }

        Map<String, Object> originalPayload = parseMap(record.getPayload());
        Map<String, Object> finalPayload = originalPayload;
        if ("MODIFY".equals(decision)) {
            finalPayload = validateModifiedPayload(originalPayload, request.modifiedPayload());
        }
        String userName = kbAccess.resolveUserName(tenantId, userId);
        if (!StringUtils.hasText(userName)) {
            userName = String.valueOf(userId);
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Map<String, Object> decisionMap = new LinkedHashMap<>();
        decisionMap.put("decision", decision);
        decisionMap.put("decidedBy", String.valueOf(userId));
        decisionMap.put("decidedByName", userName);
        decisionMap.put("decidedAt", TimeFormat.gmt(now));
        decisionMap.put("comment", comment);
        String decisionJson = toJson(decisionMap);

        if ("REJECT".equals(decision)) {
            int updated = confirmationMapper.markRejected(confirmationId, tenantId, decisionJson, currentVersion);
            if (updated == 0) {
                throw new BizException(ErrorCode.STATE_CONFLICT, "confirmation status changed, please refresh and retry");
            }
            stepMapper.failByConfirmation(tenantId, confirmationId, "USER_REJECTED", "user rejected confirmation");
            if ("CALENDAR_INVITE".equals(record.getConfirmationType())) {
                executionService.handleInvitationRejected(confirmationId, tenantId);
            }
            if (task != null && !TERMINAL_TASK_STATUSES.contains(task.getStatus())) {
                stepMapper.skipPendingSteps(task.getId(), tenantId);
                taskExecution.failTask(task.getId(), tenantId, "USER_REJECTED",
                        "user rejected confirmation", "你已拒绝该操作，任务已终止。", true);
            }
            audit.recordOutcome(user, tenantId, userId, "CONFIRMATION_REJECT", "CONFIRMATION",
                    String.valueOf(confirmationId), decision + ":" + comment, true, "", "",
                    record.getTaskId(), userId, now);
            Confirmation saved = confirmationMapper.selectCenterById(confirmationId, tenantId);
            return toView(saved == null ? record : saved);
        }

        String payloadJson = toJson(finalPayload);
        int updated = confirmationMapper.markExecuting(confirmationId, tenantId, decisionJson, payloadJson,
                currentVersion);
        if (updated == 0) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "confirmation status changed, please refresh and retry");
        }
        Confirmation saved = confirmationMapper.selectCenterById(confirmationId, tenantId);
        audit.recordOutcome(user, tenantId, userId,
                "MODIFY".equals(decision) ? "CONFIRMATION_MODIFY" : "CONFIRMATION_APPROVE",
                "CONFIRMATION", String.valueOf(confirmationId), decision + ":" + comment, true, "", "",
                record.getTaskId(), userId, now);
        executionService.executeAsync(confirmationId, tenantId, TraceContext.currentOrNew());
        return toView(saved == null ? record : saved);
    }

    // ================================================================== 过期处理

    @Override
    public void expireOverdue(long tenantId) {
        List<Confirmation> expired = confirmationMapper.selectExpiredPending(tenantId);
        if (expired == null || expired.isEmpty()) {
            return;
        }
        for (Confirmation record : expired) {
            expireOne(record);
        }
    }

    private void expireOne(Confirmation record) {
        int updated = confirmationMapper.markExpired(record.getId(), record.getTenantId());
        if (updated == 0) {
            return;
        }
        stepMapper.failByConfirmation(record.getTenantId(), record.getId(), "B0100", "confirmation expired");
        if (record.getTaskId() != null) {
            Task task = taskMapper.selectTaskById(record.getTaskId(), record.getTenantId());
            if (task != null && !TERMINAL_TASK_STATUSES.contains(task.getStatus())) {
                stepMapper.skipPendingSteps(task.getId(), record.getTenantId());
                taskExecution.failTask(task.getId(), record.getTenantId(), "B0100", "confirmation expired",
                        "确认已过期，请重新发起。", true);
            }
        }
        audit.recordOutcome(null, record.getTenantId(),
                record.getRequestedBy() == null ? 0L : record.getRequestedBy(),
                "CONFIRMATION_EXPIRED", "CONFIRMATION", String.valueOf(record.getId()),
                String.valueOf(record.getId()), false, "B0100", "confirmation expired",
                record.getTaskId(), null, null);
    }

    // ================================================================== 权限与辅助

    private void requireDecisionAccess(Confirmation record, UserPrincipal user, long tenantId, long userId) {
        if (canDecide(record, user, tenantId, userId)) {
            return;
        }
        audit.recordOutcome(user, tenantId, userId, "CONFIRMATION_ACCESS_DENIED", "CONFIRMATION",
                String.valueOf(record.getId()), String.valueOf(record.getId()),
                false, ErrorCode.DATA_FORBIDDEN.getCode(), "no permission to access confirmation",
                record.getTaskId(), null, null);
        throw new BizException(ErrorCode.DATA_FORBIDDEN,
                "confirmation is not accessible to current user: " + record.getId());
    }

    private boolean canDecide(Confirmation record, UserPrincipal user, long tenantId, long userId) {
        if (record.getRequestedBy() != null && record.getRequestedBy() == userId) {
            return true;
        }
        if (record.getTaskId() != null) {
            Task task = taskMapper.selectTaskById(record.getTaskId(), tenantId);
            if (task != null && task.getUserId() != null && task.getUserId() == userId) {
                return true;
            }
        }
        if (user != null) {
            EffectiveDataScope scope = dataScopeService.resolve(user);
            if (scope.isAll()) {
                return true;
            }
            if (scope.hasDept()) {
                Long requesterDept = record.getRequestedBy() == null
                        ? null : taskMapper.selectUserDept(tenantId, record.getRequestedBy());
                if (requesterDept != null && scope.deptIds().contains(String.valueOf(requesterDept))) {
                    return true;
                }
            }
        }
        return false;
    }

    private Map<String, Object> validateModifiedPayload(Map<String, Object> original, Map<String, Object> modified) {
        Set<String> editable = editableFields(original);
        for (String key : modified.keySet()) {
            if (!original.containsKey(key)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "cannot modify non-editable field: " + key);
            }
        }
        Map<String, Object> merged = new LinkedHashMap<>(original);
        for (Map.Entry<String, Object> e : original.entrySet()) {
            String key = e.getKey();
            if (!modified.containsKey(key)) {
                continue;
            }
            if (!jsonEquals(e.getValue(), modified.get(key))) {
                if (!editable.contains(key)) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "field is not editable: " + key);
                }
                merged.put(key, modified.get(key));
            }
        }
        return merged;
    }

    private Set<String> editableFields(Map<String, Object> payload) {
        Set<String> result = new HashSet<>();
        Object editableFields = payload.get("editableFields");
        if (editableFields instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
        }
        Object editable = payload.get("editable");
        if (editable instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() != null && isTrue(e.getValue())) {
                    result.add(String.valueOf(e.getKey()));
                }
            }
        } else if (editable instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
        }
        for (Map.Entry<String, Object> e : payload.entrySet()) {
            if (e.getValue() instanceof Map<?, ?> fieldMap && isTrue(fieldMap.get("editable"))) {
                result.add(e.getKey());
            }
        }
        return result;
    }

    private boolean isTrue(Object value) {
        return Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value));
    }

    private boolean jsonEquals(Object a, Object b) {
        JsonNode left = objectMapper.valueToTree(a);
        JsonNode right = objectMapper.valueToTree(b);
        return Objects.equals(left, right);
    }

    private List<String> normalizeStatuses(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of("PENDING");
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String item : raw) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            for (String part : item.split(",")) {
                String status = part.trim().toUpperCase(Locale.ROOT);
                if (status.isEmpty()) {
                    continue;
                }
                if (!STATUSES.contains(status)) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "invalid status: " + part);
                }
                result.add(status);
            }
        }
        return result.isEmpty() ? List.of("PENDING") : new ArrayList<>(result);
    }

    private ConfirmationView toView(Confirmation r) {
        return new ConfirmationView(
                String.valueOf(r.getId()),
                nullToEmpty(r.getConfirmationType()),
                r.getTaskId() == null ? "" : String.valueOf(r.getTaskId()),
                r.getStepId() == null ? "" : String.valueOf(r.getStepId()),
                nullToEmpty(r.getTitle()),
                nullToEmpty(r.getSummary()),
                parseMap(r.getPayload()),
                nullToEmpty(r.getRiskLevel()),
                nullToEmpty(r.getStatus()),
                r.getVersion() == null ? 0 : r.getVersion(),
                TimeFormat.gmt(r.getExpiresAt()),
                parseMap(r.getDecision()),
                parseMap(r.getExecutionResult()),
                TimeFormat.gmt(r.getCreatedAt()),
                TimeFormat.gmt(r.getUpdatedAt()));
    }

    private ConfirmationSummaryView toSummary(Confirmation r) {
        return new ConfirmationSummaryView(
                String.valueOf(r.getId()),
                nullToEmpty(r.getConfirmationType()),
                r.getTaskId() == null ? "" : String.valueOf(r.getTaskId()),
                r.getStepId() == null ? "" : String.valueOf(r.getStepId()),
                nullToEmpty(r.getTitle()),
                nullToEmpty(r.getSummary()),
                buildPayloadSummary(r),
                nullToEmpty(r.getRiskLevel()),
                nullToEmpty(r.getStatus()),
                r.getVersion() == null ? 0 : r.getVersion(),
                TimeFormat.gmt(r.getExpiresAt()),
                parseMap(r.getDecision()),
                parseMap(r.getExecutionResult()),
                TimeFormat.gmt(r.getCreatedAt()),
                TimeFormat.gmt(r.getUpdatedAt()),
                buildRelatedId(r));
    }

    /** 13.9 待我确认角标关联：从 payload 依次取 scheduleId → draftId → workItemId → fileId。 */
    private String buildRelatedId(Confirmation r) {
        Map<String, Object> payload = parseMap(r.getPayload());
        for (String key : List.of("scheduleId", "draftId", "workItemId", "fileId")) {
            Object value = payload.get(key);
            if (value != null && StringUtils.hasText(String.valueOf(value))) {
                return String.valueOf(value).trim();
            }
        }
        return "";
    }

    private String buildPayloadSummary(Confirmation r) {
        if (StringUtils.hasText(r.getSummary())) {
            return truncate(r.getSummary().trim(), 200);
        }
        Map<String, Object> payload = parseMap(r.getPayload());
        if (payload.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (Map.Entry<String, Object> e : payload.entrySet()) {
            if (count >= 4) {
                break;
            }
            if (count > 0) {
                sb.append("；");
            }
            String value = String.valueOf(e.getValue());
            sb.append(e.getKey()).append("=").append(truncate(value, 60));
            count++;
        }
        return truncate(sb.toString(), 200);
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

    private static long parseId(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.PARAM_MISSING, field + " is required");
        }
        try {
            long id = Long.parseLong(raw.trim());
            if (id <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return id;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid " + field + ": " + raw);
        }
    }

    private static Long parseDeptId(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            long value = Long.parseLong(raw.trim());
            return value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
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
}
