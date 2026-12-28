package com.yushou.api.task.service.impl;

import com.yushou.api.task.service.TaskCenterService;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.task.service.TaskRunService;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.model.entity.Conversation;
import com.yushou.model.entity.ConversationMessage;
import com.yushou.mapper.ConversationMapper;
import com.yushou.mapper.ConversationMessageMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageResult;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.TraceContext;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.support.KbIds;
import com.yushou.api.task.dto.CreateTaskRequest;
import com.yushou.api.task.dto.StatusTransitionRequest;
import com.yushou.api.task.dto.TaskAcceptedResponse;
import com.yushou.api.task.dto.TaskDetailView;
import com.yushou.api.task.dto.TaskEventItem;
import com.yushou.api.task.dto.TaskEventsResponse;
import com.yushou.api.task.dto.TaskStepView;
import com.yushou.api.task.dto.TaskSummaryView;
import com.yushou.api.task.dto.TaskTakeoverRequest;
import com.yushou.api.task.dto.TaskTakeoverResponse;
import com.yushou.api.task.dto.TaskTransitionResponse;
import com.yushou.model.entity.TaskEvent;
import com.yushou.model.entity.Task;
import com.yushou.model.entity.TaskStep;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskEventMapper;
import com.yushou.mapper.TaskStepMapper;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 第十三章任务中心：13.1 创建任务、13.2 列表、13.3 详情、13.4 步骤、13.5 事件时间线、
 * 13.6 SSE 流、13.7 状态流转、13.8 人工接管。
 */
@Service
public class TaskCenterServiceImpl implements TaskCenterService {

    private static final Logger log = LoggerFactory.getLogger(TaskCenterServiceImpl.class);

    private static final Set<String> TASK_SCENES = Set.of(
            "MEETING_MINUTES", "DOCUMENT_PROCESSING", "SCHEDULE_MANAGEMENT",
            "KNOWLEDGE_QA", "TASK_COLLABORATION");
    private static final Set<String> TASK_STATUSES = Set.of(
            "CREATED", "PLANNING", "RUNNING", "WAITING_CONFIRM", "PAUSED", "SUCCEEDED", "FAILED", "CANCELLED");
    private static final Set<String> TARGET_STATUSES = Set.of("PAUSED", "RUNNING", "CANCELLED", "PLANNING");
    private static final Set<String> TERMINAL_STATUSES = Set.of("SUCCEEDED", "FAILED", "CANCELLED");
    private static final Set<String> DEPT_VIEW_ROLES = Set.of("DEPT_MANAGER", "PLATFORM_ADMIN", "EXECUTIVE");
    private static final Set<String> ALL_VIEW_ROLES = Set.of("PLATFORM_ADMIN", "EXECUTIVE");
    /** 管理任务权限码：取消、重试、接管任务（管理者/平台管理员可操作租户内全部任务，部门主管限本部门） */
    private static final String PERM_TASK_MANAGE = "task:manage";
    private static final Set<String> ALLOWED_ATTACHMENT_EXT = Set.of(
            "doc", "docx", "pdf", "ppt", "pptx", "xls", "xlsx", "txt", "md",
            "png", "jpg", "jpeg", "webp", "m4a", "mp3", "wav");
    private static final int MAX_TEXT_CHARS = 4000;
    private static final int MAX_ATTACHMENTS = 20;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_EVENT_LIMIT = 200;
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TaskExecutionService taskExecution;
    private final TaskRunService taskRunService;
    private final TaskMapper taskMapper;
    private final TaskStepMapper stepMapper;
    private final TaskEventMapper eventMapper;
    private final ConfirmationMapper confirmationMapper;
    private final KbAccessService kbAccess;
    private final DocAccessService docAccess;
    private final ConversationMapper conversationMapper;
    private final ConversationMessageMapper messageMapper;
    private final FileObjectMapper fileObjectMapper;
    private final DocumentMapper documentMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor sseExecutor;

    public TaskCenterServiceImpl(TaskExecutionService taskExecution,
                             TaskRunService taskRunService,
                             TaskMapper taskMapper,
                             TaskStepMapper stepMapper,
                             TaskEventMapper eventMapper,
                             ConfirmationMapper confirmationMapper,
                             KbAccessService kbAccess,
                             DocAccessService docAccess,
                             ConversationMapper conversationMapper,
                             ConversationMessageMapper messageMapper,
                             FileObjectMapper fileObjectMapper,
                             DocumentMapper documentMapper,
                             KnowledgeBaseMapper kbMapper,
                             AuditService audit,
                             ObjectMapper objectMapper,
                             @Qualifier("yushouSseExecutor") ThreadPoolTaskExecutor sseExecutor) {
        this.taskExecution = taskExecution;
        this.taskRunService = taskRunService;
        this.taskMapper = taskMapper;
        this.stepMapper = stepMapper;
        this.eventMapper = eventMapper;
        this.confirmationMapper = confirmationMapper;
        this.kbAccess = kbAccess;
        this.docAccess = docAccess;
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.fileObjectMapper = fileObjectMapper;
        this.documentMapper = documentMapper;
        this.kbMapper = kbMapper;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.sseExecutor = sseExecutor;
    }

    // ================================================================== 13.1 手工创建任务

    @Override
    public TaskAcceptedResponse create(CreateTaskRequest request) {
        UserPrincipal user = kbAccess.requireUser();
        kbAccess.requirePermission(user, "task:create");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        if (request == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "request body is required");
        }
        String scene = normalizeTaskScene(request.scene());

        String title = trimToEmpty(request.title());
        if (title.length() > 100) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "title must be at most 100 characters");
        }
        Map<String, Object> rawInput = request.input();
        if (rawInput == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "input is required");
        }

        Object textObj = rawInput.get("text");
        if (textObj != null && !(textObj instanceof String)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "input.text must be a string");
        }
        String text = textObj == null ? "" : ((String) textObj).trim();
        if (text.length() > MAX_TEXT_CHARS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "input.text must be at most 4000 characters");
        }

        List<Map<String, Object>> attachments = validateAttachments(rawInput.get("attachments"), tenantId, userId);
        if (text.isEmpty() && attachments.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "input must contain text or attachments");
        }

        Map<String, Object> parameters = validateParameters(scene, rawInput.get("parameters"), tenantId, user);

        Long conversationId = resolveConversationId(request.conversationId(), tenantId, userId);
        Long sourceMessageId = resolveSourceMessageId(request.sourceMessageId(), conversationId, tenantId, userId);
        if (conversationId == null && sourceMessageId != null) {
            ConversationMessage message = messageMapper.selectById(sourceMessageId, tenantId);
            if (message != null) {
                conversationId = message.getConversationId();
            }
        }

        Map<String, Object> normalizedInput = new LinkedHashMap<>();
        normalizedInput.put("text", text);
        normalizedInput.put("attachments", attachments);
        normalizedInput.put("parameters", parameters);
        if (rawInput.containsKey("sceneHint")) {
            normalizedInput.put("sceneHint", rawInput.get("sceneHint"));
        }

        if (title.isEmpty()) {
            title = buildTitle(scene, text, attachments);
        }

        long taskId = SnowflakeIdGenerator.nextId();
        List<String> agents = List.of("SUPERVISOR", agentCodeOf(scene));
        taskExecution.createTask(taskId, tenantId, userId, scene, title, conversationId, sourceMessageId,
                normalizedInput, agents);
        audit.record(user, tenantId, userId, "TASK_CREATE", "TASK", String.valueOf(taskId),
                scene + ":" + title, taskId);
        taskRunService.submit(taskId, tenantId, userId, user, scene, TraceContext.currentOrNew());
        return new TaskAcceptedResponse(String.valueOf(taskId), "CREATED");
    }

    // ================================================================== 13.2 任务列表

    @Override
    public PageResult<TaskSummaryView> list(List<String> statusRaw, String sceneRaw, String keyword,
                                            String conversationIdRaw, String createdFromRaw, String createdToRaw,
                                            Integer pageNum, Integer pageSize, String sortByRaw,
                                            String sortOrderRaw, String viewRaw) {
        UserPrincipal user = kbAccess.requireUser();
        kbAccess.requirePermission(user, "task:read");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");

        String view = StringUtils.hasText(viewRaw) ? viewRaw.trim().toLowerCase(Locale.ROOT) : "mine";
        Long deptId = null;
        if ("mine".equals(view)) {
            // 默认本人
        } else if ("dept".equals(view)) {
            if (!hasAnyRole(user, DEPT_VIEW_ROLES)) {
                throw new BizException(ErrorCode.FORBIDDEN, "view=dept is not allowed for current user");
            }
            deptId = parseDeptId(user.deptId());
            if (deptId == null) {
                throw new BizException(ErrorCode.FORBIDDEN, "current user has no department scope");
            }
        } else if ("all".equals(view)) {
            if (!hasAnyRole(user, ALL_VIEW_ROLES)) {
                throw new BizException(ErrorCode.FORBIDDEN, "view=all is not allowed for current user");
            }
        } else {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid view: " + viewRaw);
        }

        List<String> statuses = normalizeStatuses(statusRaw);
        String scene = StringUtils.hasText(sceneRaw) ? sceneRaw.trim().toUpperCase(Locale.ROOT) : null;
        String keywordLike = StringUtils.hasText(keyword) ? escapeLike(keyword.trim()) : null;
        Long conversationId = StringUtils.hasText(conversationIdRaw)
                ? parseId(conversationIdRaw, "conversationId") : null;
        OffsetDateTime createdFrom = parseTime(createdFromRaw, "createdFrom", false);
        OffsetDateTime createdTo = parseTime(createdToRaw, "createdTo", true);
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "createdFrom must be earlier than createdTo");
        }
        String sortBy = StringUtils.hasText(sortByRaw) ? sortByRaw.trim() : "createdAt";
        if (!Set.of("createdAt", "updatedAt", "elapsedMs").contains(sortBy)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "unsupported sortBy: " + sortByRaw);
        }
        String sortOrder = StringUtils.hasText(sortOrderRaw) ? sortOrderRaw.trim().toUpperCase(Locale.ROOT) : "DESC";
        if (!"ASC".equals(sortOrder) && !"DESC".equals(sortOrder)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid sortOrder: " + sortOrderRaw);
        }
        int page = pageNum == null || pageNum < 1 ? 1 : pageNum;
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "pageSize must be between 1 and 100");
        }
        long total = taskMapper.countList(tenantId, view, userId, deptId, statuses, scene, keywordLike,
                conversationId, createdFrom, createdTo);
        if (total == 0) {
            return PageResult.empty(page, size);
        }
        long pages = (total + size - 1) / size;
        if (page > pages) {
            page = (int) pages;
        }
        long offset = (long) (page - 1) * size;
        List<Task> rows = taskMapper.selectTaskList(tenantId, view, userId, deptId, statuses, scene,
                keywordLike, conversationId, createdFrom, createdTo, sortBy, sortOrder, size, offset);
        List<TaskSummaryView> list = new ArrayList<>(rows.size());
        for (Task row : rows) {
            list.add(toSummary(row));
        }
        return PageResult.of(page, size, total, list);
    }

    // ================================================================== 13.3~13.6

    @Override
    public TaskDetailView detail(String taskIdRaw) {
        Task task = requireAccessibleTask(taskIdRaw);
        return toDetail(task);
    }

    @Override
    public List<TaskStepView> steps(String taskIdRaw) {
        Task task = requireAccessibleTask(taskIdRaw);
        List<TaskStep> rows = stepMapper.selectByTask(task.getId(), task.getTenantId());
        List<TaskStepView> result = new ArrayList<>(rows.size());
        for (TaskStep step : rows) {
            result.add(toStepView(step));
        }
        return result;
    }

    @Override
    public TaskEventsResponse events(String taskIdRaw, String afterSeqRaw, Integer limitRaw) {
        Task task = requireAccessibleTask(taskIdRaw);
        Long afterSeq = parseOptionalLong(afterSeqRaw, "afterSeq");
        int limit = limitRaw == null ? 50 : limitRaw;
        if (limit < 1 || limit > MAX_EVENT_LIMIT) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "limit must be between 1 and 200");
        }
        List<TaskEvent> rows = eventMapper.selectAfter(task.getId(), task.getTenantId(), afterSeq, limit);
        List<TaskEventItem> events = new ArrayList<>();
        Long lastSeq = afterSeq;
        for (TaskEvent row : rows) {
            lastSeq = row.getId();
            if ("message.delta".equals(row.getEventType())) {
                // 流式增量不进入时间线，仅保留在 SSE 事件流中
                continue;
            }
            events.add(toTimelineItem(row));
        }
        String nextSeq = lastSeq == null ? "0" : String.valueOf(lastSeq);
        return new TaskEventsResponse(events, nextSeq);
    }

    @Override
    public SseEmitter stream(String taskIdRaw, String lastEventIdRaw) {
        Task task = requireAccessibleTask(taskIdRaw);
        long lastEventId = 0L;
        if (StringUtils.hasText(lastEventIdRaw)) {
            try {
                lastEventId = Long.parseLong(lastEventIdRaw.trim());
                if (lastEventId < 0) {
                    throw new NumberFormatException("negative");
                }
            } catch (NumberFormatException e) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid Last-Event-ID: " + lastEventIdRaw);
            }
        }
        long taskId = task.getId();
        long tenantId = task.getTenantId();
        long initialLastEventId = lastEventId;

        SseEmitter emitter = new SseEmitter(0L);
        AtomicBoolean stopped = new AtomicBoolean(false);
        emitter.onCompletion(() -> stopped.set(true));
        emitter.onTimeout(() -> {
            stopped.set(true);
            emitter.complete();
        });
        emitter.onError(e -> stopped.set(true));
        try {
            sseExecutor.execute(() -> streamLoop(emitter, stopped, taskId, tenantId, initialLastEventId));
        } catch (Exception e) {
            log.error("submit SSE stream failed, taskId={}", taskId, e);
            emitter.completeWithError(e);
        }
        return emitter;
    }

    private void streamLoop(SseEmitter emitter, AtomicBoolean stopped, long taskId, long tenantId,
                            long initialLastEventId) {
        long lastId = initialLastEventId;
        long lastSendAt = System.currentTimeMillis();
        try {
            while (!stopped.get()) {
                List<TaskEvent> events = eventMapper.selectAfter(taskId, tenantId, lastId, 200);
                if (!events.isEmpty()) {
                    for (TaskEvent event : events) {
                        sendEvent(emitter, event);
                        lastId = event.getId();
                        lastSendAt = System.currentTimeMillis();
                    }
                    if (events.size() == 200) {
                        continue;
                    }
                }
                Task task = taskMapper.selectTaskById(taskId, tenantId);
                if (task == null || TERMINAL_STATUSES.contains(task.getStatus())) {
                    // 状态更新与终态事件写入存在极小时间差，补发一次尾部事件后关闭
                    sleepQuietly(200L);
                    List<TaskEvent> tail = eventMapper.selectAfter(taskId, tenantId, lastId, 200);
                    for (TaskEvent event : tail) {
                        sendEvent(emitter, event);
                        lastId = event.getId();
                    }
                    break;
                }
                long now = System.currentTimeMillis();
                if (now - lastSendAt >= 15_000L) {
                    emitter.send(SseEmitter.event().comment("ping"));
                    lastSendAt = now;
                }
                sleepQuietly(200L);
            }
            if (!stopped.get()) {
                emitter.complete();
            }
        } catch (Exception e) {
            // 客户端断开时 send 会抛 IOException，直接结束即可
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // ignore
            }
        }
    }

    private void sendEvent(SseEmitter emitter, TaskEvent event) throws Exception {
        emitter.send(SseEmitter.event()
                .id(String.valueOf(event.getId()))
                .name(event.getEventType())
                .data(event.getPayload() == null ? "{}" : event.getPayload()));
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ================================================================== 13.7 状态流转

    @Override
    public TaskTransitionResponse transition(String taskIdRaw, StatusTransitionRequest request) {
        UserPrincipal user = kbAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long taskId = parseId(taskIdRaw, "taskId");
        Task task = taskMapper.selectTaskById(taskId, tenantId);
        if (task == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "task not found: " + taskId);
        }
        if (request == null || !StringUtils.hasText(request.targetStatus())) {
            throw new BizException(ErrorCode.PARAM_MISSING, "targetStatus is required");
        }
        String target = request.targetStatus().trim().toUpperCase(Locale.ROOT);
        if (!TARGET_STATUSES.contains(target)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid targetStatus: " + request.targetStatus());
        }
        String reason = trimToEmpty(request.reason());
        if (reason.length() > 200) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "reason must be at most 200 characters");
        }

        if (!canManageTask(user, tenantId, userId, task)) {
            recordDenied(user, tenantId, userId, "TASK_STATUS_TRANSITION", String.valueOf(taskId),
                    taskId, "no permission to change task status");
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "task is not accessible to current user: " + taskId);
        }

        String current = task.getStatus();
        if (Boolean.TRUE.equals(task.getTakenOverFlag()) && !"CANCELLED".equals(target)) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "task has been taken over and can only be cancelled");
        }
        boolean allowed = switch (target) {
            case "PAUSED" -> "RUNNING".equals(current);
            case "RUNNING" -> "PAUSED".equals(current);
            case "CANCELLED" -> TASK_STATUSES.contains(current) && !"SUCCEEDED".equals(current)
                    && !"CANCELLED".equals(current);
            case "PLANNING" -> "FAILED".equals(current);
            default -> false;
        };
        if (!allowed) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "task status transition not allowed: " + current + " -> " + target);
        }

        int progress = task.getProgress() == null ? 0 : task.getProgress();
        String stepCode = task.getCurrentStepCode() == null ? "" : task.getCurrentStepCode();
        if ("PLANNING".equals(target)) {
            taskMapper.resetForRetry(taskId, tenantId);
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("taskId", String.valueOf(taskId));
            event.put("status", "PLANNING");
            event.put("previousStatus", current);
            event.put("occurredAt", TimeFormat.gmt(OffsetDateTime.now(ZoneOffset.UTC)));
            taskExecution.appendEvent(tenantId, taskId, "task.status", event);
            taskRunService.submit(taskId, tenantId, task.getUserId(), user, task.getScene(), TraceContext.currentOrNew());
        } else {
            if ("CANCELLED".equals(target)) {
                progress = task.getProgress() == null ? 0 : task.getProgress();
            }
            taskExecution.transitionTo(taskId, tenantId, target, progress, stepCode);
            if ("CANCELLED".equals(target)) {
                stepMapper.cancelOpenSteps(taskId, tenantId);
                confirmationMapper.cancelPendingByTask(tenantId, taskId);
            } else if ("RUNNING".equals(target)) {
                if (!taskRunService.isActive(taskId)) {
                    taskRunService.submit(taskId, tenantId, task.getUserId(), user, task.getScene(), TraceContext.currentOrNew());
                }
            }
        }
        Task saved = taskMapper.selectTaskById(taskId, tenantId);
        audit.record(user, tenantId, userId, "TASK_STATUS_TRANSITION", "TASK", String.valueOf(taskId),
                current + "->" + target + (reason.isEmpty() ? "" : ":" + reason), taskId);
        return new TaskTransitionResponse(String.valueOf(taskId), saved == null ? target : saved.getStatus(),
                saved == null ? TimeFormat.gmt(OffsetDateTime.now(ZoneOffset.UTC)) : TimeFormat.gmt(saved.getUpdatedAt()));
    }

    // ================================================================== 13.8 人工接管

    @Override
    public TaskTakeoverResponse takeover(String taskIdRaw, TaskTakeoverRequest request) {
        UserPrincipal user = kbAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long taskId = parseId(taskIdRaw, "taskId");
        Task task = taskMapper.selectTaskById(taskId, tenantId);
        if (task == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "task not found: " + taskId);
        }
        if (!canManageTask(user, tenantId, userId, task)) {
            recordDenied(user, tenantId, userId, "TASK_TAKEOVER", String.valueOf(taskId),
                    taskId, "no permission to take over task");
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "task is not accessible to current user: " + taskId);
        }
        String reason = request == null ? "" : trimToEmpty(request.reason());
        if (reason.length() > 200) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "reason must be at most 200 characters");
        }
        String current = task.getStatus();
        if (!Set.of("RUNNING", "WAITING_CONFIRM", "PAUSED").contains(current)) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "task status does not allow takeover: " + current);
        }
        if (Boolean.TRUE.equals(task.getTakenOverFlag()) && "PAUSED".equals(current)) {
            return new TaskTakeoverResponse(String.valueOf(taskId), "PAUSED", true,
                    nullToEmpty(task.getTakenOverByName()), TimeFormat.gmt(task.getTakenOverAt()));
        }
        String userName = kbAccess.resolveUserName(tenantId, userId);
        if (!StringUtils.hasText(userName)) {
            userName = String.valueOf(userId);
        }
        taskMapper.updateTakeover(taskId, tenantId, userId, userName);
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("taskId", String.valueOf(taskId));
        event.put("status", "PAUSED");
        event.put("previousStatus", current);
        event.put("occurredAt", TimeFormat.gmt(OffsetDateTime.now(ZoneOffset.UTC)));
        taskExecution.appendEvent(tenantId, taskId, "task.status", event);
        Task saved = taskMapper.selectTaskById(taskId, tenantId);
        audit.record(user, tenantId, userId, "TASK_TAKEOVER", "TASK", String.valueOf(taskId),
                (reason.isEmpty() ? "takeover" : reason), taskId);
        return new TaskTakeoverResponse(String.valueOf(taskId), "PAUSED", true,
                saved == null ? userName : nullToEmpty(saved.getTakenOverByName()),
                TimeFormat.gmt(saved == null ? OffsetDateTime.now(ZoneOffset.UTC) : saved.getTakenOverAt()));
    }

    // ================================================================== 视图转换与校验辅助

    private Task requireAccessibleTask(String taskIdRaw) {
        UserPrincipal user = kbAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long taskId = parseId(taskIdRaw, "taskId");
        Task task = taskMapper.selectTaskById(taskId, tenantId);
        if (task == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "task not found: " + taskId);
        }
        if (!canAccessTask(user, tenantId, userId, task)) {
            recordDenied(user, tenantId, userId, "TASK_ACCESS_DENIED", String.valueOf(taskId),
                    taskId, "no data permission for task");
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "task is not accessible to current user: " + taskId);
        }
        return task;
    }

    /**
     * 任务管理权限（取消/重试/接管/状态流转）：任务发起人本人，或持有 task:manage 且数据范围可达该任务
     * （管理者/平台管理员覆盖租户内全部任务，部门主管限本部门，普通员工仅本人）。
     */
    private boolean canManageTask(UserPrincipal user, long tenantId, long userId, Task task) {
        if (task.getUserId() != null && task.getUserId() == userId) {
            return true;
        }
        return kbAccess.hasPermission(user, PERM_TASK_MANAGE) && canAccessTask(user, tenantId, userId, task);
    }

    private boolean canAccessTask(UserPrincipal user, long tenantId, long userId, Task task) {
        if (task.getUserId() != null && task.getUserId() == userId) {
            return true;
        }
        if (hasAnyRole(user, ALL_VIEW_ROLES)) {
            return true;
        }
        if (user.hasRole("DEPT_MANAGER")) {
            Long userDept = parseDeptId(user.deptId());
            Long taskDept = task.getUserId() == null ? null : taskMapper.selectUserDept(tenantId, task.getUserId());
            return userDept != null && userDept.equals(taskDept);
        }
        return false;
    }

    private void recordDenied(UserPrincipal user, long tenantId, long userId, String action,
                              String resourceId, Long taskId, String message) {
        audit.recordOutcome(user, tenantId, userId, action, "TASK", resourceId, resourceId,
                false, ErrorCode.DATA_FORBIDDEN.getCode(), message, taskId, null, null);
    }

    private TaskSummaryView toSummary(Task task) {
        return new TaskSummaryView(
                String.valueOf(task.getId()),
                nullToEmpty(task.getTitle()),
                nullToEmpty(task.getScene()),
                nullToEmpty(task.getStatus()),
                task.getProgress() == null ? 0 : task.getProgress(),
                nullToEmpty(task.getCurrentStepCode()),
                effectiveElapsed(task),
                TimeFormat.gmt(task.getCreatedAt()),
                TimeFormat.gmt(task.getUpdatedAt()),
                TimeFormat.gmt(task.getFinishedAt()));
    }

    private TaskDetailView toDetail(Task task) {
        return new TaskDetailView(
                String.valueOf(task.getId()),
                nullToEmpty(task.getScene()),
                nullToEmpty(task.getTitle()),
                nullToEmpty(task.getStatus()),
                task.getConversationId() == null ? "" : String.valueOf(task.getConversationId()),
                task.getSourceMessageId() == null ? "" : String.valueOf(task.getSourceMessageId()),
                parseMapJson(task.getInput()),
                nullToEmpty(task.getResultSummary()),
                parseMapJson(task.getOutputRefs()),
                parseMapJson(task.getError()),
                parseStringList(task.getAgentCodes()),
                task.getProgress() == null ? 0 : task.getProgress(),
                nullToEmpty(task.getCurrentStepCode()),
                Boolean.TRUE.equals(task.getTakenOverFlag()),
                nullToEmpty(task.getTakenOverByName()),
                TimeFormat.gmt(task.getTakenOverAt()),
                effectiveElapsed(task),
                TimeFormat.gmt(task.getCreatedAt()),
                TimeFormat.gmt(task.getUpdatedAt()),
                TimeFormat.gmt(task.getFinishedAt()));
    }

    private TaskStepView toStepView(TaskStep step) {
        return new TaskStepView(
                String.valueOf(step.getId()),
                String.valueOf(step.getTaskId()),
                nullToEmpty(step.getStepCode()),
                nullToEmpty(step.getStepName()),
                step.getSeq() == null ? 0 : step.getSeq(),
                nullToEmpty(step.getStatus()),
                nullToEmpty(step.getAgentCode()),
                step.getConfirmationId() == null ? "" : String.valueOf(step.getConfirmationId()),
                parseStringList(step.getToolNames()),
                nullToEmpty(step.getInputSummary()),
                nullToEmpty(step.getOutputSummary()),
                nullToEmpty(step.getErrorCode()),
                nullToEmpty(step.getErrorMessage()),
                TimeFormat.gmt(step.getStartedAt()),
                TimeFormat.gmt(step.getFinishedAt()),
                step.getElapsedMs() == null ? 0L : step.getElapsedMs());
    }

    private TaskEventItem toTimelineItem(TaskEvent event) {
        Map<String, Object> p = parseMapJson(event.getPayload());
        String type = nullToEmpty(event.getEventType());
        String eventType = type.replace('.', '_').toUpperCase(Locale.ROOT);
        String status = "";
        String title = "";
        String detail = "";
        switch (type) {
            case "task.status" -> {
                status = stringValue(p.get("status"));
                String previous = stringValue(p.get("previousStatus"));
                title = "任务状态：" + status;
                detail = previous.isEmpty() ? status : previous + " → " + status;
            }
            case "step.status" -> {
                status = stringValue(p.get("status"));
                String stepCode = stringValue(p.get("stepCode"));
                title = "步骤「" + stepCode + "」" + stepStatusText(status);
                detail = "执行器 " + nullToEmpty(stringValue(p.get("agentCode")))
                        + "，耗时 " + numberValue(p.get("elapsedMs")) + " ms";
            }
            case "task.completed" -> {
                status = "SUCCEEDED";
                title = "任务已完成";
                detail = "耗时 " + numberValue(p.get("elapsedMs")) + " ms";
            }
            case "task.failed" -> {
                status = "FAILED";
                title = "任务失败";
                String tip = stringValue(p.get("userTip"));
                detail = truncate(StringUtils.hasText(tip) ? tip : stringValue(p.get("errorMessage")), 200);
            }
            case "confirmation.required" -> {
                status = "WAITING_CONFIRM";
                title = "需要确认：" + stringValue(p.get("title"));
                detail = "类型 " + stringValue(p.get("confirmationType"))
                        + "，过期时间 " + stringValue(p.get("expiresAt"));
            }
            case "message.completed" -> {
                status = "COMPLETED";
                title = "消息生成完成";
                String content = stringValue(p.get("content"));
                detail = "共 " + content.length() + " 字";
            }
            default -> {
                title = eventType;
            }
        }
        return new TaskEventItem(String.valueOf(event.getId()), eventType, title,
                truncate(detail, 200), status, TimeFormat.gmt(event.getCreatedAt()));
    }

    private static String stepStatusText(String status) {
        return switch (status) {
            case "SUCCEEDED" -> "已完成";
            case "FAILED" -> "失败";
            case "RUNNING" -> "执行中";
            case "SKIPPED" -> "已跳过";
            case "CANCELLED" -> "已取消";
            case "WAITING_CONFIRM" -> "等待确认";
            default -> "待执行";
        };
    }

    private static long effectiveElapsed(Task task) {
        long elapsed = task.getElapsedMs() == null ? 0L : task.getElapsedMs();
        if (!TERMINAL_STATUSES.contains(task.getStatus()) && task.getCreatedAt() != null) {
            long computed = Duration.between(task.getCreatedAt(), OffsetDateTime.now(ZoneOffset.UTC)).toMillis();
            return Math.max(0L, computed);
        }
        return elapsed;
    }

    // ------------------------------------------------------------------ 创建入参校验

    private String normalizeTaskScene(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.PARAM_MISSING, "scene is required");
        }
        String scene = raw.trim().toUpperCase(Locale.ROOT);
        if (!TASK_SCENES.contains(scene)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid scene for task creation: " + raw);
        }
        return scene;
    }

    private List<Map<String, Object>> validateAttachments(Object raw, long tenantId, long userId) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (raw == null) {
            return result;
        }
        if (!(raw instanceof List<?> list)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "input.attachments must be an array");
        }
        if (list.size() > MAX_ATTACHMENTS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "attachments must contain at most 20 items");
        }
        Set<Long> seen = new LinkedHashSet<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "attachments item must be an object with fileId");
            }
            Object fileIdObj = map.get("fileId");
            if (fileIdObj == null || !StringUtils.hasText(String.valueOf(fileIdObj))) {
                throw new BizException(ErrorCode.PARAM_MISSING, "attachments.fileId is required");
            }
            long fileId = parseId(String.valueOf(fileIdObj), "attachments.fileId");
            if (!seen.add(fileId)) {
                continue;
            }
            FileObject file = fileObjectMapper.selectActive(fileId, tenantId);
            if (file == null || file.getUploaderId() == null || file.getUploaderId() != userId) {
                throw new BizException(ErrorCode.DATA_FORBIDDEN, "attachment is not accessible to current user: " + fileId);
            }
            if (!"AVAILABLE".equals(file.getStatus())) {
                throw new BizException(ErrorCode.DATA_FORBIDDEN, "attachment is not available: " + fileId);
            }
            String ext = extensionOf(file.getName());
            if (!ALLOWED_ATTACHMENT_EXT.contains(ext)) {
                throw new BizException(ErrorCode.UNSUPPORTED_MEDIA, "unsupported attachment type: " + ext);
            }
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("fileId", String.valueOf(fileId));
            meta.put("name", nullToEmpty(file.getName()));
            meta.put("mimeType", nullToEmpty(file.getMimeType()));
            meta.put("sizeBytes", file.getSizeBytes() == null ? 0L : file.getSizeBytes());
            result.add(meta);
        }
        return result;
    }

    private Map<String, Object> validateParameters(String scene, Object raw, long tenantId, UserPrincipal user) {
        if (raw == null) {
            return new LinkedHashMap<>();
        }
        if (!(raw instanceof Map<?, ?> rawMap)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "input.parameters must be an object");
        }
        Map<String, Object> params = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : rawMap.entrySet()) {
            if (e.getKey() != null) {
                params.put(String.valueOf(e.getKey()), e.getValue());
            }
        }
        if ("DOCUMENT_PROCESSING".equals(scene) && params.containsKey("documentIds")) {
            List<String> docIds = validateDocumentIds(params.get("documentIds"), tenantId, user);
            params.put("documentIds", docIds);
        } else if ("KNOWLEDGE_QA".equals(scene) && params.containsKey("knowledgeBaseIds")) {
            List<String> kbIds = validateKnowledgeBaseIds(params.get("knowledgeBaseIds"), tenantId, user);
            params.put("knowledgeBaseIds", kbIds);
        } else if ("MEETING_MINUTES".equals(scene) && params.get("meetingId") != null) {
            params.put("meetingId", scalarText(params.get("meetingId"), "parameters.meetingId", 64));
        } else if ("SCHEDULE_MANAGEMENT".equals(scene) && params.get("draftId") != null) {
            params.put("draftId", scalarText(params.get("draftId"), "parameters.draftId", 64));
        } else if ("TASK_COLLABORATION".equals(scene)) {
            if (params.get("sourceType") != null) {
                params.put("sourceType", scalarText(params.get("sourceType"), "parameters.sourceType", 64));
            }
            if (params.get("sourceId") != null) {
                params.put("sourceId", scalarText(params.get("sourceId"), "parameters.sourceId", 128));
            }
        }
        return params;
    }

    private List<String> validateDocumentIds(Object raw, long tenantId, UserPrincipal user) {
        if (!(raw instanceof List<?> list)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "parameters.documentIds must be an array");
        }
        if (list.size() > 20) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "documentIds must contain at most 20 items");
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (Object item : list) {
            long docId = parseId(String.valueOf(item), "parameters.documentIds");
            if (!result.add(String.valueOf(docId))) {
                continue;
            }
            Document doc = documentMapper.selectActive(docId, tenantId);
            if (doc == null) {
                throw new BizException(ErrorCode.NOT_FOUND, "document not found: " + docId);
            }
            docAccess.requireReadable(doc, user);
        }
        return new ArrayList<>(result);
    }

    private List<String> validateKnowledgeBaseIds(Object raw, long tenantId, UserPrincipal user) {
        if (!(raw instanceof List<?> list)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "parameters.knowledgeBaseIds must be an array");
        }
        if (list.size() > 50) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "knowledgeBaseIds must contain at most 50 items");
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (Object item : list) {
            long kbId = parseId(String.valueOf(item), "parameters.knowledgeBaseIds");
            if (!result.add(String.valueOf(kbId))) {
                continue;
            }
            KnowledgeBase kb = kbAccess.requireKb(tenantId, kbId);
            if (!kbAccess.canRead(kb, user)) {
                throw new BizException(ErrorCode.DATA_FORBIDDEN, "knowledge base is not visible to current user: " + kbId);
            }
        }
        return new ArrayList<>(result);
    }

    private String scalarText(Object value, String field, int maxLength) {
        if (!(value instanceof String) && !(value instanceof Number)) {
            throw new BizException(ErrorCode.PARAM_INVALID, field + " must be a string or number");
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, field + " is required");
        }
        if (text.length() > maxLength) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, field + " is too long");
        }
        return text;
    }

    private Long resolveConversationId(String raw, long tenantId, long userId) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        long conversationId = parseId(raw, "conversationId");
        Conversation conversation = conversationMapper.selectActive(conversationId, tenantId);
        if (conversation == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "conversation not found: " + conversationId);
        }
        if (conversation.getUserId() == null || conversation.getUserId() != userId) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "conversation is not accessible to current user: " + conversationId);
        }
        return conversationId;
    }

    private Long resolveSourceMessageId(String raw, Long conversationId, long tenantId, long userId) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        long messageId = parseId(raw, "sourceMessageId");
        ConversationMessage message = messageMapper.selectById(messageId, tenantId);
        if (message == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "message not found: " + messageId);
        }
        if (message.getUserId() == null || message.getUserId() != userId) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "message is not accessible to current user: " + messageId);
        }
        if (conversationId != null && message.getConversationId() != null
                && !conversationId.equals(message.getConversationId())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "sourceMessageId does not belong to conversationId");
        }
        return messageId;
    }

    private String buildTitle(String scene, String text, List<Map<String, Object>> attachments) {
        String summary;
        if (StringUtils.hasText(text)) {
            summary = text.replaceAll("\\s+", " ");
        } else if (!attachments.isEmpty()) {
            summary = "附件 " + attachments.get(0).get("name");
        } else {
            summary = "手工任务";
        }
        return truncate(sceneName(scene) + "：" + summary, 100);
    }

    private List<String> normalizeStatuses(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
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
                if (!TASK_STATUSES.contains(status)) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "invalid status: " + part);
                }
                result.add(status);
            }
        }
        return new ArrayList<>(result);
    }

    private OffsetDateTime parseTime(String raw, String field, boolean endOfDay) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String value = raw.trim();
        try {
            if (value.length() == 10 && value.matches("\\d{4}-\\d{2}-\\d{2}")) {
                LocalDate date = LocalDate.parse(value);
                LocalDateTime ldt = endOfDay ? date.atTime(23, 59, 59) : date.atStartOfDay();
                return OffsetDateTime.of(ldt, ZoneOffset.UTC);
            }
            if (value.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")) {
                return OffsetDateTime.of(LocalDateTime.parse(value, DATE_TIME), ZoneOffset.UTC);
            }
            return OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC);
        } catch (Exception e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid " + field + ": " + raw);
        }
    }

    private static Long parseOptionalLong(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            long value = Long.parseLong(raw.trim());
            if (value < 0) {
                throw new NumberFormatException("negative");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid " + field + ": " + raw);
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

    private static boolean hasAnyRole(UserPrincipal user, Set<String> roles) {
        if (user == null) {
            return false;
        }
        for (String role : user.roles()) {
            if (roles.contains(role)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> parseMapJson(String json) {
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

    private List<String> parseStringList(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<Object> raw = objectMapper.readValue(json, new TypeReference<List<Object>>() {
            });
            if (raw == null) {
                return List.of();
            }
            List<String> result = new ArrayList<>(raw.size());
            for (Object item : raw) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
            return result;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String sceneName(String scene) {
        return switch (scene) {
            case "MEETING_MINUTES" -> "会议纪要";
            case "DOCUMENT_PROCESSING" -> "文档处理";
            case "SCHEDULE_MANAGEMENT" -> "日程管理";
            case "KNOWLEDGE_QA" -> "知识问答";
            case "TASK_COLLABORATION" -> "任务协同";
            default -> "任务";
        };
    }

    private static String agentCodeOf(String scene) {
        return switch (scene) {
            case "MEETING_MINUTES" -> "MEETING_AGENT";
            case "SCHEDULE_MANAGEMENT" -> "SCHEDULE_AGENT";
            case "TASK_COLLABORATION" -> "TASK_AGENT";
            case "DOCUMENT_PROCESSING" -> "DOCUMENT_AGENT";
            default -> "KNOWLEDGE_QA_AGENT";
        };
    }

    private static String extensionOf(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static long numberValue(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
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
