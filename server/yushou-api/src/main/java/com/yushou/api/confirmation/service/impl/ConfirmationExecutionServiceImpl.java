package com.yushou.api.confirmation.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.config.AsyncConfig;
import com.yushou.api.confirmation.service.ConfirmationExecutionService;
import com.yushou.api.knowledge.service.KbIndexService;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort;
import com.yushou.api.modules.feishu.port.FeishuTaskPort;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.DocumentSummaryMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.MeetingMinuteMapper;
import com.yushou.mapper.NotificationMapper;
import com.yushou.mapper.ScheduleMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.mapper.WorkItemMapper;
import com.yushou.model.entity.Confirmation;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.model.entity.MeetingMinute;
import com.yushou.model.entity.Notification;
import com.yushou.model.entity.Schedule;
import com.yushou.model.entity.Task;
import com.yushou.model.entity.UserIdentity;
import com.yushou.model.entity.WorkItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 确认单执行器：决策 APPROVE/MODIFY 后由后台线程执行外部写操作并回写确认单。
 *
 * <p>已接入 6 类：{@code DOCUMENT_DELETE}（逻辑删除文档）、{@code CALENDAR_CREATE/UPDATE/DELETE}
 * （飞书日历并回写 schedule）、{@code WORK_ITEM_SYNC}（飞书任务并回写 work_item）、
 * {@code MINUTES_DISTRIBUTE}（纪要分发：卡片 → 待办 → 飞书任务 → 纪要 CONFIRMED）。
 * 外部写一律带确定性幂等键；单条失败写入 executionResult.failures 并保留草稿/待办可重试。</p>
 */
@Service
public class ConfirmationExecutionServiceImpl implements ConfirmationExecutionService {

    private static final Logger log = LoggerFactory.getLogger(ConfirmationExecutionServiceImpl.class);

    private static final DateTimeFormatter GMT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Set<String> TASK_TERMINAL = Set.of("SUCCEEDED", "FAILED", "CANCELLED");
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");

    private final ConfirmationMapper confirmationMapper;
    private final TaskMapper taskMapper;
    private final TaskStepMapper stepMapper;
    private final TaskExecutionService taskExecution;
    private final DocumentMapper documentMapper;
    private final DocumentSummaryMapper documentSummaryMapper;
    private final KnowledgeBaseDocumentMapper linkMapper;
    private final DocumentChunkMapper chunkMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KbIndexService indexService;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor taskExecutor;
    private final ScheduleMapper scheduleMapper;
    private final WorkItemMapper workItemMapper;
    private final MeetingMinuteMapper minuteMapper;
    private final UserIdentityMapper identityMapper;
    private final UserDirectoryPort userDirectoryPort;
    private final NotificationMapper notificationMapper;
    private final FeishuCalendarPort feishuCalendarPort;
    private final FeishuTaskPort feishuTaskPort;

    public ConfirmationExecutionServiceImpl(ConfirmationMapper confirmationMapper,
                                            TaskMapper taskMapper,
                                            TaskStepMapper stepMapper,
                                            TaskExecutionService taskExecution,
                                            DocumentMapper documentMapper,
                                            DocumentSummaryMapper documentSummaryMapper,
                                            KnowledgeBaseDocumentMapper linkMapper,
                                            DocumentChunkMapper chunkMapper,
                                            KnowledgeBaseMapper kbMapper,
                                            KbIndexService indexService,
                                            AuditService audit,
                                            ObjectMapper objectMapper,
                                            @Qualifier(AsyncConfig.TASK_EXECUTOR) ThreadPoolTaskExecutor taskExecutor,
                                            ScheduleMapper scheduleMapper,
                                            WorkItemMapper workItemMapper,
                                            MeetingMinuteMapper minuteMapper,
                                            UserIdentityMapper identityMapper,
                                            UserDirectoryPort userDirectoryPort,
                                            NotificationMapper notificationMapper,
                                            FeishuCalendarPort feishuCalendarPort,
                                            FeishuTaskPort feishuTaskPort) {
        this.confirmationMapper = confirmationMapper;
        this.taskMapper = taskMapper;
        this.stepMapper = stepMapper;
        this.taskExecution = taskExecution;
        this.documentMapper = documentMapper;
        this.documentSummaryMapper = documentSummaryMapper;
        this.linkMapper = linkMapper;
        this.chunkMapper = chunkMapper;
        this.kbMapper = kbMapper;
        this.indexService = indexService;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.taskExecutor = taskExecutor;
        this.scheduleMapper = scheduleMapper;
        this.workItemMapper = workItemMapper;
        this.minuteMapper = minuteMapper;
        this.identityMapper = identityMapper;
        this.userDirectoryPort = userDirectoryPort;
        this.notificationMapper = notificationMapper;
        this.feishuCalendarPort = feishuCalendarPort;
        this.feishuTaskPort = feishuTaskPort;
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
                case "CALENDAR_CREATE" -> executeCalendarCreate(record, payload);
                case "CALENDAR_UPDATE" -> executeCalendarUpdate(record, payload);
                case "CALENDAR_DELETE" -> executeCalendarDelete(record, payload);
                case "CALENDAR_INVITE" -> executeCalendarInvite(record, payload);
                case "WORK_ITEM_SYNC" -> executeWorkItemSync(record, payload);
                case "MINUTES_DISTRIBUTE" -> executeMinutesDistribute(record, payload);
                case "APPROVAL_SUBMIT" -> executeApprovalSubmit(record, payload);
                default -> ExecutionOutcome.fail("C0201", "external execution is not configured for "
                        + record.getConfirmationType(), "外部系统尚未接入，确认单未能执行。");
            };
        } catch (BizException e) {
            log.warn("confirmation execution failed, confirmationId={}, code={}", confirmationId, e.getErrorCode());
            outcome = ExecutionOutcome.fail(e.getErrorCode(),
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), e.getUserTip());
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

    // ================================================================== DOCUMENT_DELETE

    private ExecutionOutcome executeDocumentDelete(Confirmation record, Map<String, Object> payload) {
        List<Long> documentIds = extractDocumentIds(payload);
        if (documentIds.isEmpty()) {
            return ExecutionOutcome.fail("A0402", "payload.documentId is missing or invalid", "确认单内容不完整，无法删除文档。");
        }
        long tenantId = tenant(record);
        if (documentIds.size() == 1) {
            long documentId = documentIds.get(0);
            Document doc = documentMapper.selectAny(documentId, tenantId);
            if (doc == null) {
                return ExecutionOutcome.fail("A0420", "document not found: " + documentId, "文档不存在或已被删除。");
            }
            return ExecutionOutcome.ok(deleteDocumentRow(record, tenantId, doc));
        }
        // 批量删除：逐条执行并汇总结果，已删除的文档按幂等成功处理
        List<Map<String, Object>> results = new ArrayList<>();
        List<String> failedDocumentIds = new ArrayList<>();
        for (Long documentId : documentIds) {
            Document doc = documentMapper.selectAny(documentId, tenantId);
            if (doc == null) {
                failedDocumentIds.add(String.valueOf(documentId));
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("documentId", String.valueOf(documentId));
                item.put("deleted", false);
                item.put("error", "document not found");
                results.add(item);
                continue;
            }
            try {
                Map<String, Object> item = deleteDocumentRow(record, tenantId, doc);
                item.put("documentId", String.valueOf(documentId));
                results.add(item);
            } catch (Exception e) {
                log.warn("batch document delete item failed, confirmationId={}, documentId={}",
                        record.getId(), documentId, e);
                failedDocumentIds.add(String.valueOf(documentId));
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("documentId", String.valueOf(documentId));
                item.put("deleted", false);
                item.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                results.add(item);
            }
        }
        if (!failedDocumentIds.isEmpty()) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("results", results);
            data.put("failedDocumentIds", failedDocumentIds);
            return ExecutionOutcome.failWithResult("A0420",
                    "batch delete partially failed: " + failedDocumentIds,
                    "部分文档删除失败，请稍后重试或核对文档状态。", data);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("documentIds", documentIds.stream().map(String::valueOf).toList());
        result.put("deletedCount", results.size());
        result.put("results", results);
        return ExecutionOutcome.ok(result);
    }

    /** 解析确认单 payload 中的文档 ID：兼容单条 documentId 与批量 documentIds 两种结构 */
    private List<Long> extractDocumentIds(Map<String, Object> payload) {
        List<Long> ids = new ArrayList<>();
        Object batch = payload.get("documentIds");
        if (batch instanceof List<?> list) {
            for (Object item : list) {
                Long id = parseLong(item);
                if (id != null && id > 0 && !ids.contains(id)) {
                    ids.add(id);
                }
            }
        }
        if (ids.isEmpty()) {
            Long single = parseLong(payload.get("documentId"));
            if (single != null && single > 0) {
                ids.add(single);
            }
        }
        return ids;
    }

    /** 删除单份文档（解绑知识库、清理切片/摘要、逻辑删除、写审计），重复删除幂等返回 */
    private Map<String, Object> deleteDocumentRow(Confirmation record, long tenantId, Document doc) {
        long documentId = doc.getId();
        if (doc.getDeletedAt() != null) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("documentId", String.valueOf(documentId));
            result.put("deleted", true);
            result.put("alreadyDeleted", true);
            return result;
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
        documentSummaryMapper.deleteByDocument(tenantId, documentId);
        audit.record(null, tenantId, record.getRequestedBy() == null ? 0L : record.getRequestedBy(),
                "DOCUMENT_DELETE", "DOCUMENT", String.valueOf(documentId),
                "confirmation:" + record.getId(), record.getTaskId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("documentId", String.valueOf(documentId));
        result.put("deleted", true);
        result.put("kbIds", kbIdTexts);
        return result;
    }

    // ================================================================== CALENDAR_CREATE

    private ExecutionOutcome executeCalendarCreate(Confirmation record, Map<String, Object> payload) {
        long tenantId = tenant(record);
        long organizerId = record.getRequestedBy() == null ? 0L : record.getRequestedBy();
        String title = stringValue(payload.get("title")).trim();
        OffsetDateTime start = parseTime(payload.get("startTime"));
        OffsetDateTime end = parseTime(payload.get("endTime"));
        if (!StringUtils.hasText(title) || start == null || end == null || !end.isAfter(start)) {
            return ExecutionOutcome.fail("A0402", "payload requires title and valid startTime/endTime",
                    "日程信息不完整，无法创建。");
        }
        String location = stringValue(payload.get("location"));
        String roomId = stringValue(payload.get("roomId"));
        String roomName = stringValue(payload.get("roomName"));
        List<String> attendeeIds = stringList(payload.get("attendeeUserIds"));
        List<Integer> reminderMinutes = intList(payload.get("reminderMinutes"));
        String priority = normalizeSchedulePriority(payload.get("priority"));
        String description = truncate(stringValue(payload.get("description")), 1000);

        // 飞书日历邀约必须使用参会人的飞书 open_id（平台 userId 与 open_id 不是同一体系，直接传会被飞书忽略）
        List<String> feishuAttendeeIds = resolveFeishuAttendeeIds(tenantId, attendeeIds);
        FeishuCalendarPort.CreatedEvent created = feishuCalendarPort.createEvent(
                new FeishuCalendarPort.CreateEventCommand(title, start, end, feishuAttendeeIds, location, roomId,
                        reminderMinutes, idempotencyKey(record)));
        if (created == null || !StringUtils.hasText(created.eventId())) {
            return ExecutionOutcome.fail("C0201", "feishu calendar createEvent returned empty eventId",
                    "飞书日程创建失败，请稍后重试。");
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Long draftId = parseLong(payload.get("draftId"));
        Schedule existing = draftId == null ? null : scheduleMapper.selectBySourceDraftId(tenantId, draftId);
        long scheduleId;
        String organizerName = resolveUserName(tenantId, organizerId);
        if (existing != null) {
            scheduleMapper.markCreatedSynced(existing.getId(), tenantId, created.eventId(),
                    priority, description, now);
            scheduleId = existing.getId();
            organizerName = StringUtils.hasText(existing.getOrganizerName())
                    ? existing.getOrganizerName() : organizerName;
        } else {
            Schedule schedule = new Schedule();
            schedule.setId(SnowflakeIdGenerator.nextId());
            schedule.setTenantId(tenantId);
            schedule.setOrganizerId(organizerId);
            schedule.setOrganizerName(organizerName);
            schedule.setTitle(truncate(title, 100));
            schedule.setPriority(priority);
            schedule.setDescription(description);
            schedule.setStartTime(start);
            schedule.setEndTime(end);
            schedule.setLocation(truncate(location, 200));
            schedule.setRoomId(truncate(roomId, 64));
            schedule.setRoomName(truncate(roomName, 100));
            schedule.setAttendees(buildAttendeesJson(tenantId, attendeeIds, organizerId));
            schedule.setReminderMinutes(toJson(reminderMinutes));
            schedule.setSource("PLATFORM");
            schedule.setExternalEventId(created.eventId());
            schedule.setSyncStatus("SYNCED");
            schedule.setStatus("ACTIVE");
            schedule.setSourceDraftId(draftId);
            schedule.setVersion(0);
            schedule.setCreatedAt(now);
            schedule.setUpdatedAt(now);
            scheduleMapper.insertSchedule(schedule);
            scheduleId = schedule.getId();
        }
        // 平台内为除组织者外的每位参会人生成「待我确认」邀请，供其接受/拒绝
        createCalendarInvitations(tenantId, organizerId, organizerName, scheduleId, title, start, end,
                location, attendeeIds);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scheduleId", String.valueOf(scheduleId));
        result.put("draftId", draftId == null ? "" : String.valueOf(draftId));
        result.put("externalEventId", created.eventId());
        result.put("meetingUrl", nullToEmpty(created.meetingUrl()));
        result.put("syncStatus", "SYNCED");
        return ExecutionOutcome.ok(result);
    }

    // ================================================================== CALENDAR_UPDATE

    private ExecutionOutcome executeCalendarUpdate(Confirmation record, Map<String, Object> payload) {
        long tenantId = tenant(record);
        Long scheduleId = parseLong(payload.get("scheduleId"));
        if (scheduleId == null || scheduleId <= 0) {
            return ExecutionOutcome.fail("A0402", "payload.scheduleId is missing or invalid", "确认单内容不完整，无法修改日程。");
        }
        Schedule schedule = scheduleMapper.selectByIdAndTenant(scheduleId, tenantId);
        if (schedule == null) {
            return ExecutionOutcome.fail("A0420", "schedule not found: " + scheduleId, "日程不存在或已被删除。");
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String eventId = firstText(payload.get("externalEventId"), schedule.getExternalEventId());
        if (!StringUtils.hasText(eventId)) {
            scheduleMapper.markSyncFailed(scheduleId, tenantId, now);
            return ExecutionOutcome.fail("A0430", "schedule has no externalEventId to update",
                    "日程尚未同步到飞书，请重新创建日程。");
        }
        String title = firstText(payload.get("title"), schedule.getTitle());
        OffsetDateTime start = parseTime(payload.get("startTime"));
        OffsetDateTime end = parseTime(payload.get("endTime"));
        if (start == null) {
            start = schedule.getStartTime();
        }
        if (end == null) {
            end = schedule.getEndTime();
        }
        if (!StringUtils.hasText(title) || start == null || end == null || !end.isAfter(start)) {
            return ExecutionOutcome.fail("A0402", "payload requires valid title/startTime/endTime",
                    "日程信息不完整，无法修改。");
        }
        String location = payload.containsKey("location")
                ? stringValue(payload.get("location")) : nullToEmpty(schedule.getLocation());
        String roomId = payload.containsKey("roomId")
                ? stringValue(payload.get("roomId")) : nullToEmpty(schedule.getRoomId());
        String roomName = payload.containsKey("roomName")
                ? stringValue(payload.get("roomName")) : nullToEmpty(schedule.getRoomName());
        List<String> attendeeIds = payload.containsKey("attendeeUserIds")
                ? stringList(payload.get("attendeeUserIds")) : new ArrayList<>();
        List<Integer> reminderMinutes = payload.containsKey("reminderMinutes")
                ? intList(payload.get("reminderMinutes")) : new ArrayList<>();
        Long organizerIdObj = schedule.getOrganizerId() != null ? schedule.getOrganizerId() : record.getRequestedBy();
        long organizerId = organizerIdObj == null ? 0L : organizerIdObj;
        String attendeesJson = payload.containsKey("attendees")
                ? toJson(payload.get("attendees")) : buildAttendeesJson(tenantId, attendeeIds, organizerId);
        String priority = payload.containsKey("priority")
                ? normalizeSchedulePriority(payload.get("priority"))
                : normalizeSchedulePriority(schedule.getPriority());
        String description = payload.containsKey("description")
                ? truncate(stringValue(payload.get("description")), 1000)
                : nullToEmpty(schedule.getDescription());

        List<String> feishuAttendeeIds = resolveFeishuAttendeeIds(tenantId, attendeeIds);
        FeishuCalendarPort.UpdatedEvent updated;
        try {
            updated = feishuCalendarPort.updateEvent(
                    new FeishuCalendarPort.UpdateEventCommand(eventId, title, start, end, feishuAttendeeIds, location,
                            reminderMinutes, idempotencyKey(record)));
        } catch (BizException e) {
            scheduleMapper.markSyncFailed(scheduleId, tenantId, now);
            return ExecutionOutcome.fail(e.getErrorCode(),
                    e.getMessage() == null ? "feishu calendar updateEvent failed" : e.getMessage(),
                    StringUtils.hasText(e.getUserTip()) ? e.getUserTip() : "飞书日程修改失败，请稍后重试。");
        }
        if (updated == null || !updated.updatedFlag()) {
            scheduleMapper.markSyncFailed(scheduleId, tenantId, now);
            return ExecutionOutcome.fail("C0201", "feishu calendar updateEvent did not apply",
                    "飞书日程修改失败，请稍后重试。");
        }
        Schedule toSave = new Schedule();
        toSave.setId(scheduleId);
        toSave.setTenantId(tenantId);
        toSave.setTitle(truncate(title, 100));
        toSave.setPriority(priority);
        toSave.setDescription(description);
        toSave.setStartTime(start);
        toSave.setEndTime(end);
        toSave.setLocation(truncate(location, 200));
        toSave.setRoomId(truncate(roomId, 64));
        toSave.setRoomName(truncate(roomName, 100));
        toSave.setAttendees(attendeesJson);
        toSave.setReminderMinutes(toJson(reminderMinutes));
        toSave.setExternalEventId(StringUtils.hasText(updated.eventId()) ? updated.eventId() : eventId);
        int rows = scheduleMapper.updateFromConfirmation(toSave, now);
        if (rows == 0) {
            return ExecutionOutcome.fail("A0430", "schedule is not active: " + scheduleId, "日程状态已变化，请刷新后重试。");
        }
        if (payload.containsKey("attendeeUserIds")) {
            List<Long> keepUserIds = new ArrayList<>();
            for (String raw : attendeeIds) {
                Long uid = parseLong(raw);
                if (uid != null && uid > 0) {
                    keepUserIds.add(uid);
                }
            }
            if (organizerId > 0 && !keepUserIds.contains(organizerId)) {
                keepUserIds.add(organizerId);
            }
            confirmationMapper.cancelPendingCalendarInvitesExcept(tenantId, String.valueOf(scheduleId), keepUserIds);
            String organizerName = StringUtils.hasText(schedule.getOrganizerName())
                    ? schedule.getOrganizerName() : resolveUserName(tenantId, organizerId);
            createCalendarInvitations(tenantId, organizerId, organizerName, scheduleId, title, start, end,
                    location, attendeeIds);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scheduleId", String.valueOf(scheduleId));
        result.put("externalEventId", toSave.getExternalEventId());
        result.put("updated", true);
        result.put("syncStatus", "SYNCED");
        return ExecutionOutcome.ok(result);
    }

    // ================================================================== CALENDAR_DELETE

    private ExecutionOutcome executeCalendarDelete(Confirmation record, Map<String, Object> payload) {
        long tenantId = tenant(record);
        Long scheduleId = parseLong(payload.get("scheduleId"));
        if (scheduleId == null || scheduleId <= 0) {
            return ExecutionOutcome.fail("A0402", "payload.scheduleId is missing or invalid", "确认单内容不完整，无法取消日程。");
        }
        Schedule schedule = scheduleMapper.selectByIdAndTenant(scheduleId, tenantId);
        if (schedule == null) {
            return ExecutionOutcome.fail("A0420", "schedule not found: " + scheduleId, "日程不存在或已被删除。");
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String eventId = firstText(payload.get("externalEventId"), schedule.getExternalEventId());
        if ("CANCELLED".equals(schedule.getStatus())) {
            confirmationMapper.cancelPendingCalendarInvites(tenantId, String.valueOf(scheduleId));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("scheduleId", String.valueOf(scheduleId));
            result.put("externalEventId", eventId);
            result.put("cancelled", true);
            result.put("alreadyCancelled", true);
            return ExecutionOutcome.ok(result);
        }
        if (StringUtils.hasText(eventId)) {
            FeishuCalendarPort.DeletedEvent deleted;
            try {
                deleted = feishuCalendarPort.deleteEvent(eventId, idempotencyKey(record));
            } catch (BizException e) {
                scheduleMapper.markSyncFailed(scheduleId, tenantId, now);
                return ExecutionOutcome.fail(e.getErrorCode(),
                        e.getMessage() == null ? "feishu calendar deleteEvent failed" : e.getMessage(),
                        StringUtils.hasText(e.getUserTip()) ? e.getUserTip() : "飞书日程取消失败，请稍后重试。");
            }
            if (deleted == null || !deleted.cancelledFlag()) {
                scheduleMapper.markSyncFailed(scheduleId, tenantId, now);
                return ExecutionOutcome.fail("C0201", "feishu calendar deleteEvent did not apply",
                        "飞书日程取消失败，请稍后重试。");
            }
        }
        scheduleMapper.markCancelled(scheduleId, tenantId, now);
        confirmationMapper.cancelPendingCalendarInvites(tenantId, String.valueOf(scheduleId));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scheduleId", String.valueOf(scheduleId));
        result.put("externalEventId", eventId);
        result.put("cancelled", true);
        result.put("syncStatus", "SYNCED");
        return ExecutionOutcome.ok(result);
    }

    // ================================================================== WORK_ITEM_SYNC

    private ExecutionOutcome executeWorkItemSync(Confirmation record, Map<String, Object> payload) {
        long tenantId = tenant(record);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        List<Map<String, Object>> items = mapList(payload.get("items"));
        if (items.isEmpty()) {
            List<String> ids = stringList(payload.get("workItemIds"));
            for (String idText : ids) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("workItemId", idText);
                items.add(item);
            }
        }
        if (items.isEmpty()) {
            return ExecutionOutcome.fail("A0402", "payload.items is empty", "确认单中没有可同步的待办。");
        }
        int synced = 0;
        List<Map<String, Object>> failures = new ArrayList<>();
        List<Map<String, Object>> results = new ArrayList<>();
        for (Map<String, Object> item : items) {
            Long workItemId = parseLong(item.get("workItemId"));
            if (workItemId == null || workItemId <= 0) {
                failures.add(failure("", "A0402", "invalid workItemId"));
                continue;
            }
            WorkItem workItem = workItemMapper.selectByIdAndTenant(workItemId, tenantId);
            if (workItem == null) {
                failures.add(failure(String.valueOf(workItemId), "A0420", "work item not found"));
                continue;
            }
            try {
                String externalTaskId = nullToEmpty(workItem.getExternalTaskId()).trim();
                String key = "work-item-" + workItemId + "-" + workItemHash(workItem);
                if (!StringUtils.hasText(externalTaskId)) {
                    FeishuTaskPort.CreatedTask created = feishuTaskPort.createTask(
                            new FeishuTaskPort.CreateTaskCommand(
                                    truncate(nullToEmpty(workItem.getTitle()), 120),
                                    truncate(nullToEmpty(workItem.getDescription()), 2000),
                                    workItem.getDueTime(),
                                    workItem.getOwnerId() == null ? "" : String.valueOf(workItem.getOwnerId()),
                                    key));
                    if (created == null || !StringUtils.hasText(created.taskId())) {
                        throw new BizException(ErrorCode.FEISHU_API_ERROR,
                                "feishu task createTask returned empty taskId");
                    }
                    externalTaskId = created.taskId();
                } else {
                    FeishuTaskPort.UpdatedTask updated = feishuTaskPort.updateTask(
                            new FeishuTaskPort.UpdateTaskCommand(externalTaskId,
                                    truncate(nullToEmpty(workItem.getTitle()), 120),
                                    truncate(nullToEmpty(workItem.getDescription()), 2000),
                                    nullToEmpty(workItem.getStatus()),
                                    workItem.getOwnerId() == null ? "" : String.valueOf(workItem.getOwnerId()),
                                    workItem.getDueTime(), key));
                    if (updated == null || !updated.updatedFlag()) {
                        throw new BizException(ErrorCode.FEISHU_API_ERROR,
                                "feishu task updateTask did not apply");
                    }
                }
                workItemMapper.updateSyncResult(workItemId, tenantId, externalTaskId, "SYNCED", now);
                synced++;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("workItemId", String.valueOf(workItemId));
                row.put("externalTaskId", externalTaskId);
                row.put("syncStatus", "SYNCED");
                results.add(row);
            } catch (Exception e) {
                String code = e instanceof BizException be ? be.getErrorCode() : ErrorCode.FEISHU_API_ERROR.getCode();
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                workItemMapper.updateSyncResult(workItemId, tenantId,
                        nullToEmpty(workItem.getExternalTaskId()), "SYNC_FAILED", now);
                failures.add(failure(String.valueOf(workItemId), code, message));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", items.size());
        result.put("synced", synced);
        result.put("items", results);
        result.put("failures", failures);
        if (!failures.isEmpty()) {
            String code = String.valueOf(failures.get(0).get("errorCode"));
            String tip = synced > 0
                    ? "部分待办同步失败，已同步项已回写，可对失败项重新发起同步。"
                    : "待办同步失败，待办已保留，请稍后重试。";
            return ExecutionOutcome.failWithResult(code,
                    synced + "/" + items.size() + " work items synced, " + failures.size() + " failed",
                    tip, result);
        }
        return ExecutionOutcome.ok(result);
    }

    // ================================================================== MINUTES_DISTRIBUTE

    private ExecutionOutcome executeMinutesDistribute(Confirmation record, Map<String, Object> payload) {
        long tenantId = tenant(record);
        long requestedBy = record.getRequestedBy() == null ? 0L : record.getRequestedBy();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Long meetingId = parseLong(payload.get("meetingId"));
        Long minutesId = parseLong(payload.get("minutesId"));
        if (meetingId == null || minutesId == null) {
            return ExecutionOutcome.fail("A0402", "payload.meetingId/minutesId is missing",
                    "确认单内容不完整，无法分发纪要。");
        }
        MeetingMinute minute = minuteMapper.selectMinuteById(tenantId, minutesId);
        if (minute == null) {
            return ExecutionOutcome.fail("A0420", "minutes not found: " + minutesId, "纪要不存在或已被删除。");
        }
        List<Map<String, Object>> actionItems = mapList(payload.get("actionItems"));
        int minutesVersion = intValue(payload.get("minutesVersion"), minute.getVersion() == null ? 0 : minute.getVersion());
        boolean createWorkItems = boolValue(payload.get("createWorkItems"), true);

        List<Map<String, Object>> failures = new ArrayList<>();
        List<Map<String, Object>> createdWorkItems = new ArrayList<>();
        if (createWorkItems) {
            String creatorName = resolveUserName(tenantId, requestedBy);
            for (Map<String, Object> actionItem : actionItems) {
                String title = stringValue(actionItem.get("title")).trim();
                if (!StringUtils.hasText(title)) {
                    continue;
                }
                // 支持一条待办多个责任人：每个责任人各生成一条待办任务；无责任人时仍生成一条
                List<String> ownerIds = stringList(actionItem.get("ownerIds"));
                List<String> ownerNames = stringList(actionItem.get("ownerNames"));
                if (ownerIds.isEmpty() && StringUtils.hasText(stringValue(actionItem.get("ownerId")))) {
                    ownerIds.add(stringValue(actionItem.get("ownerId")).trim());
                }
                if (ownerNames.isEmpty() && StringUtils.hasText(stringValue(actionItem.get("ownerName")))) {
                    ownerNames.add(stringValue(actionItem.get("ownerName")).trim());
                }
                while (ownerIds.size() < ownerNames.size()) {
                    ownerIds.add("");
                }
                while (ownerNames.size() < ownerIds.size()) {
                    ownerNames.add("");
                }
                if (ownerIds.isEmpty()) {
                    ownerIds.add("");
                    ownerNames.add("");
                }
                for (int oi = 0; oi < ownerIds.size(); oi++) {
                    Long ownerId = parseLong(ownerIds.get(oi));
                    String ownerName = truncate(ownerNames.get(oi), 64);
                    // 旧纪要/手填姓名可能只有姓名没有 userId：按姓名唯一匹配同租户平台用户后补绑责任人
                    if (ownerId == null && StringUtils.hasText(ownerName)) {
                        Long resolvedId = resolveOwnerByName(String.valueOf(tenantId), ownerName);
                        if (resolvedId != null) {
                            ownerId = resolvedId;
                            ownerName = truncate(resolveUserName(tenantId, resolvedId), 64);
                        }
                    }
                    try {
                        WorkItem existing = findExistingMinutesWorkItem(tenantId, meetingId, title, ownerId);
                        long workItemId;
                        boolean alreadyExists = existing != null;
                        if (alreadyExists) {
                            workItemId = existing.getId();
                            // 历史无责任人/责任人变更的待办需同步更新，避免旧记录挡住新责任人
                            if (ownerId != null && !ownerId.equals(existing.getOwnerId())) {
                                WorkItem patch = new WorkItem();
                                patch.setId(existing.getId());
                                patch.setOwnerId(ownerId);
                                patch.setOwnerName(ownerName);
                                patch.setUpdatedAt(now);
                                workItemMapper.updateById(patch);
                                existing.setOwnerId(ownerId);
                                existing.setOwnerName(ownerName);
                            }
                        } else {
                            WorkItem item = new WorkItem();
                            item.setId(SnowflakeIdGenerator.nextId());
                            item.setTenantId(tenantId);
                            item.setTitle(truncate(title, 120));
                            item.setDescription(truncate(stringValue(actionItem.get("description")), 2000));
                            item.setStatus("TODO");
                            String priority = stringValue(actionItem.get("priority")).toUpperCase(Locale.ROOT);
                            item.setPriority(PRIORITIES.contains(priority) ? priority : "MEDIUM");
                            item.setOwnerId(ownerId);
                            item.setOwnerName(ownerName);
                            item.setCreatorId(requestedBy);
                            item.setCreatorName(truncate(creatorName, 64));
                            item.setDueTime(parseTime(actionItem.get("dueTime")));
                            item.setSourceType("MEETING_MINUTES");
                            item.setSourceId(meetingId);
                            item.setExternalTaskId("");
                            item.setSyncStatus("NOT_SYNCED");
                            item.setCompletedAt(null);
                            item.setVersion(0);
                            item.setCreatedAt(now);
                            item.setUpdatedAt(now);
                            item.setDeletedAt(null);
                            workItemMapper.insertWorkItem(item);
                            workItemId = item.getId();
                        }
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("workItemId", String.valueOf(workItemId));
                        row.put("title", title);
                        row.put("ownerName", ownerName);
                        row.put("existing", alreadyExists);
                        createdWorkItems.add(row);
                    } catch (Exception e) {
                        failures.add(failure("work-item:" + title, errorCode(e), errorMessage(e)));
                    }
                }
            }
        }

        minuteMapper.markConfirmed(minutesId, tenantId, requestedBy, truncate(resolveUserName(tenantId, requestedBy), 64), now);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("meetingId", String.valueOf(meetingId));
        result.put("minutesId", String.valueOf(minutesId));
        result.put("minutesVersion", minutesVersion);
        result.put("minutesStatus", "CONFIRMED");
        result.put("workItems", createdWorkItems);
        result.put("failures", failures);
        if (!failures.isEmpty()) {
            String code = String.valueOf(failures.get(0).get("errorCode"));
            return ExecutionOutcome.failWithResult(code,
                    "minutes distribution completed with " + failures.size() + " failure(s)",
                    "纪要分发部分失败，已创建的记录已保留，可稍后重试。", result);
        }
        return ExecutionOutcome.ok(result);
    }

    private WorkItem findExistingMinutesWorkItem(long tenantId, long meetingId, String title, Long ownerId) {
        List<WorkItem> existing = workItemMapper.selectList(Wrappers.<WorkItem>lambdaQuery()
                .eq(WorkItem::getTenantId, tenantId)
                .eq(WorkItem::getSourceType, "MEETING_MINUTES")
                .eq(WorkItem::getSourceId, meetingId)
                .eq(WorkItem::getTitle, truncate(title, 120))
                .eq(ownerId != null, WorkItem::getOwnerId, ownerId)
                .isNull(ownerId == null, WorkItem::getOwnerId)
                .last("LIMIT 1"));
        return existing == null || existing.isEmpty() ? null : existing.get(0);
    }

    /** 按姓名解析同租户唯一 ACTIVE 用户，用于手填姓名/旧纪要待办补绑责任人 */
    private Long resolveOwnerByName(String tenantIdText, String ownerName) {
        if (!StringUtils.hasText(ownerName)) {
            return null;
        }
        try {
            List<UserDirectoryPort.UserMatch> matches = userDirectoryPort.resolveByTokens(
                    tenantIdText, List.of(ownerName.trim()));
            if (matches == null || matches.isEmpty()) {
                return null;
            }
            UserDirectoryPort.UserMatch match = matches.get(0);
            if (match.status() == UserDirectoryPort.MatchStatus.MATCHED && match.user() != null) {
                return parseLong(match.user().userId());
            }
        } catch (Exception e) {
            log.warn("resolve minutes owner by name failed, name={}", ownerName, e);
        }
        return null;
    }

    // ================================================================== APPROVAL_SUBMIT

    /**
     * 任务中心手工任务的结果确认（日程建议 / 任务协作建议）：确认通过即视为采纳任务结果，
     * 不再触发外部写操作；任务由 {@link #handleTask} 统一置为成功。
     */
    private ExecutionOutcome executeApprovalSubmit(Confirmation record, Map<String, Object> payload) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("approved", true);
        if (payload.get("scene") != null) {
            result.put("scene", String.valueOf(payload.get("scene")));
        }
        if (payload.get("taskId") != null) {
            result.put("taskId", String.valueOf(payload.get("taskId")));
        }
        result.put("confirmationId", String.valueOf(record.getId()));
        return ExecutionOutcome.ok(result);
    }

    // ================================================================== 任务联动

    private void handleTask(Confirmation record, ExecutionOutcome outcome, Map<String, Object> result) {
        if (record.getTaskId() == null) {
            return;
        }
        Task task = taskMapper.selectTaskById(record.getTaskId(), record.getTenantId());
        if (task == null || TASK_TERMINAL.contains(task.getStatus())) {
            return;
        }
        if (outcome.success()) {
            stepMapper.finishByConfirmationSuccess(record.getTenantId(), record.getId(),
                    truncate("确认单已执行：" + nullToEmpty(record.getTitle()), 500));
            Map<String, Object> refs = parseMap(task.getOutputRefs());
            refs.put("confirmationId", String.valueOf(record.getId()));
            refs.putAll(result);
            String summary = StringUtils.hasText(task.getResultSummary())
                    ? task.getResultSummary()
                    : truncate("确认已执行：" + nullToEmpty(record.getTitle()), 5000);
            taskExecution.completeTask(record.getTaskId(), record.getTenantId(), truncate(summary, 5000), refs);
        } else {
            stepMapper.failByConfirmation(record.getTenantId(), record.getId(),
                    outcome.errorCode(), truncate(outcome.errorMessage(), 500));
            stepMapper.skipPendingSteps(record.getTaskId(), record.getTenantId());
            taskExecution.failTask(record.getTaskId(), record.getTenantId(),
                    outcome.errorCode(), outcome.errorMessage(), outcome.userTip(), true);
        }
    }

    // ================================================================== 辅助

    private long tenant(Confirmation record) {
        return record.getTenantId() == null ? 0L : record.getTenantId();
    }

    private static String idempotencyKey(Confirmation record) {
        return "confirmation-" + record.getId();
    }

    private static String workItemHash(WorkItem item) {
        String raw = nullToEmpty(item.getTitle()) + "|" + nullToEmpty(item.getDescription()) + "|"
                + (item.getDueTime() == null ? "" : TimeFormat.gmt(item.getDueTime())) + "|"
                + (item.getOwnerId() == null ? "" : item.getOwnerId()) + "|"
                + nullToEmpty(item.getStatus()) + "|" + nullToEmpty(item.getPriority());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    private String resolveUserName(long tenantId, long userId) {
        if (userId <= 0) {
            return "";
        }
        try {
            return userDirectoryPort.findById(String.valueOf(tenantId), String.valueOf(userId))
                    .map(UserDirectoryPort.UserInfo::name).orElse("");
        } catch (Exception e) {
            return "";
        }
    }

    private String resolveFeishuOpenId(long tenantId, Long userId) {
        if (userId == null || userId <= 0) {
            return "";
        }
        try {
            UserIdentity identity = identityMapper.selectOne(Wrappers.<UserIdentity>lambdaQuery()
                    .eq(UserIdentity::getTenantId, tenantId)
                    .eq(UserIdentity::getUserId, userId)
                    .eq(UserIdentity::getProvider, "FEISHU")
                    .last("LIMIT 1"));
            return identity == null ? "" : nullToEmpty(identity.getOpenId()).trim();
        } catch (Exception e) {
            log.warn("resolve feishu openId failed, tenantId={}, userId={}", tenantId, userId);
            return "";
        }
    }

    private String buildAttendeesJson(long tenantId, List<String> attendeeIds, long organizerId) {
        List<Map<String, Object>> attendees = new ArrayList<>();
        if (attendeeIds != null && !attendeeIds.isEmpty()) {
            Map<String, String> nameMap = new LinkedHashMap<>();
            try {
                List<UserDirectoryPort.UserInfo> users = userDirectoryPort.findByIds(
                        String.valueOf(tenantId), attendeeIds);
                if (users != null) {
                    for (UserDirectoryPort.UserInfo user : users) {
                        if (user != null && user.userId() != null) {
                            nameMap.put(user.userId(), nullToEmpty(user.name()));
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("resolve attendee names failed, tenantId={}", tenantId);
            }
            String organizerIdText = organizerId > 0 ? String.valueOf(organizerId) : "";
            for (String id : attendeeIds) {
                if (!StringUtils.hasText(id)) {
                    continue;
                }
                String userId = id.trim();
                Map<String, Object> attendee = new LinkedHashMap<>();
                attendee.put("userId", userId);
                attendee.put("name", nameMap.getOrDefault(userId, ""));
                // 组织者本人若也在参与人列表中，视为已接受；其余参会人初始待回复
                attendee.put("status", userId.equals(organizerIdText) ? "ACCEPTED" : "INVITED");
                attendees.add(attendee);
            }
        }
        return toJson(attendees);
    }

    /**
     * 参会人平台 userId → 飞书 open_id：已带 ou_ 前缀的视为 open_id 直接透传；
     * 其余按 user_identity(FEISHU) 映射，未绑定飞书身份的用户跳过（不把平台 ID 当 open_id 传给飞书）。
     */
    private List<String> resolveFeishuAttendeeIds(long tenantId, List<String> attendeeIds) {
        if (attendeeIds == null || attendeeIds.isEmpty()) {
            return new ArrayList<>();
        }
        LinkedHashSet<String> resolved = new LinkedHashSet<>();
        for (String raw : attendeeIds) {
            if (!StringUtils.hasText(raw)) {
                continue;
            }
            String id = raw.trim();
            if (id.startsWith("ou_")) {
                resolved.add(id);
                continue;
            }
            Long userId = parseLong(id);
            if (userId == null || userId <= 0) {
                continue;
            }
            String openId = resolveFeishuOpenId(tenantId, userId);
            if (StringUtils.hasText(openId)) {
                resolved.add(openId);
            } else {
                log.warn("attendee has no feishu open_id binding, skip calendar invite, tenantId={}, userId={}",
                        tenantId, userId);
            }
        }
        return new ArrayList<>(resolved);
    }

    /** 为日程参会人（除组织者）创建平台「待我确认」邀请；同一日程同一参会人已创建过则跳过。 */
    private void createCalendarInvitations(long tenantId, long organizerId, String organizerName, long scheduleId,
                                           String title, OffsetDateTime start, OffsetDateTime end,
                                           String location, List<String> attendeeIds) {
        if (attendeeIds == null || attendeeIds.isEmpty() || start == null || end == null) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime expiresAt = end.isAfter(now) ? end : now.plusHours(24);
        LinkedHashSet<Long> targetUserIds = new LinkedHashSet<>();
        for (String raw : attendeeIds) {
            Long uid = parseLong(raw);
            if (uid == null || uid <= 0 || uid == organizerId) {
                continue;
            }
            targetUserIds.add(uid);
        }
        String scheduleIdText = String.valueOf(scheduleId);
        for (Long uid : targetUserIds) {
            try {
                if (confirmationMapper.countCalendarInvite(tenantId, uid, scheduleIdText) > 0) {
                    continue;
                }
                Map<String, Object> invitePayload = new LinkedHashMap<>();
                invitePayload.put("scheduleId", scheduleIdText);
                invitePayload.put("title", nullToEmpty(title));
                invitePayload.put("startTime", TimeFormat.gmt(start));
                invitePayload.put("endTime", TimeFormat.gmt(end));
                invitePayload.put("location", nullToEmpty(location));
                invitePayload.put("organizerId", String.valueOf(organizerId));
                invitePayload.put("organizerName", nullToEmpty(organizerName));
                String inviteTitle = truncate("日程邀请：" + nullToEmpty(title), 128);
                StringBuilder summary = new StringBuilder("发起人：").append(nullToEmpty(organizerName))
                        .append("；时间：").append(TimeFormat.gmt(start)).append(" 至 ").append(TimeFormat.gmt(end));
                if (StringUtils.hasText(location)) {
                    summary.append("；地点：").append(location);
                }
                confirmationMapper.insertCalendarInvite(SnowflakeIdGenerator.nextId(), tenantId, uid,
                        inviteTitle, truncate(summary.toString(), 300), toJson(invitePayload), expiresAt);
                insertInviteNotification(tenantId, uid, scheduleId, inviteTitle,
                        truncate(summary + "，请及时确认。", 500), now);
            } catch (Exception e) {
                log.warn("create calendar invitation failed, scheduleId={}, attendeeId={}", scheduleId, uid, e);
            }
        }
    }

    /** 日程邀请同时写入站内消息通知（右上角铃铛），避免只能在日程管理「待我确认」中看到。 */
    private void insertInviteNotification(long tenantId, long userId, long scheduleId,
                                          String title, String content, OffsetDateTime now) {
        try {
            Notification notification = new Notification();
            notification.setTenantId(tenantId);
            notification.setUserId(userId);
            notification.setMessageType("CONFIRM_REQUIRED");
            notification.setTitle(truncate(title, 128));
            notification.setContent(truncate(content, 500));
            notification.setBizType("SCHEDULE");
            notification.setBizId(scheduleId);
            notification.setReadStatus("UNREAD");
            notification.setChannels("[\"IN_APP\"]");
            notification.setCreatedAt(now);
            notificationMapper.insert(notification);
        } catch (Exception e) {
            log.warn("insert calendar invite notification failed, scheduleId={}, userId={}", scheduleId, userId, e);
        }
    }

    private List<Map<String, Object>> parseAttendeesJson(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<Map<String, Object>> parsed = objectMapper.readValue(json,
                    new TypeReference<List<Map<String, Object>>>() {
                    });
            List<Map<String, Object>> result = new ArrayList<>();
            if (parsed != null) {
                for (Map<String, Object> item : parsed) {
                    if (item != null) {
                        result.add(item);
                    }
                }
            }
            return result;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** 回写参会人回复状态（ACCEPTED / DECLINED）；参会人不在名单中返回 false。 */
    private boolean updateAttendeeStatus(Schedule schedule, long attendeeId, String status) {
        if (schedule == null || schedule.getId() == null) {
            return false;
        }
        List<Map<String, Object>> attendees = parseAttendeesJson(schedule.getAttendees());
        String attendeeIdText = String.valueOf(attendeeId);
        boolean found = false;
        for (Map<String, Object> attendee : attendees) {
            if (attendeeIdText.equals(stringValue(attendee.get("userId")).trim())) {
                attendee.put("status", status);
                found = true;
            }
        }
        if (!found) {
            return false;
        }
        long tenantId = schedule.getTenantId() == null ? 0L : schedule.getTenantId();
        return scheduleMapper.updateAttendees(schedule.getId(), tenantId, toJson(attendees),
                OffsetDateTime.now(ZoneOffset.UTC)) > 0;
    }

    private ExecutionOutcome executeCalendarInvite(Confirmation record, Map<String, Object> payload) {
        long tenantId = tenant(record);
        Long scheduleId = parseLong(payload.get("scheduleId"));
        if (scheduleId == null || scheduleId <= 0) {
            return ExecutionOutcome.fail("A0402", "payload.scheduleId is missing or invalid", "日程邀请信息不完整，无法处理。");
        }
        long attendeeId = record.getRequestedBy() == null ? 0L : record.getRequestedBy();
        Schedule schedule = scheduleMapper.selectByIdAndTenant(scheduleId, tenantId);
        if (schedule == null) {
            return ExecutionOutcome.fail("A0420", "schedule not found: " + scheduleId, "日程不存在或已被删除。");
        }
        if ("CANCELLED".equals(schedule.getStatus())) {
            return ExecutionOutcome.fail("A0430", "schedule is cancelled: " + scheduleId, "日程已取消，无需回复。");
        }
        if (!updateAttendeeStatus(schedule, attendeeId, "ACCEPTED")) {
            return ExecutionOutcome.fail("A0420", "attendee not found in schedule: " + attendeeId,
                    "日程中未找到你的邀请记录。");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scheduleId", String.valueOf(scheduleId));
        result.put("attendeeId", String.valueOf(attendeeId));
        result.put("attendeeStatus", "ACCEPTED");
        return ExecutionOutcome.ok(result);
    }

    @Override
    public void handleInvitationRejected(long confirmationId, long tenantId) {
        try {
            Confirmation record = confirmationMapper.selectCenterById(confirmationId, tenantId);
            if (record == null || !"CALENDAR_INVITE".equals(record.getConfirmationType())) {
                return;
            }
            Map<String, Object> payload = parseMap(record.getPayload());
            Long scheduleId = parseLong(payload.get("scheduleId"));
            if (scheduleId == null || scheduleId <= 0) {
                return;
            }
            Schedule schedule = scheduleMapper.selectByIdAndTenant(scheduleId, tenantId);
            if (schedule == null) {
                return;
            }
            long attendeeId = record.getRequestedBy() == null ? 0L : record.getRequestedBy();
            updateAttendeeStatus(schedule, attendeeId, "DECLINED");
        } catch (Exception e) {
            log.warn("handle invitation rejected failed, confirmationId={}", confirmationId, e);
        }
    }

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

    private OffsetDateTime parseTime(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof OffsetDateTime odt) {
            return odt;
        }
        String text = String.valueOf(value).trim();
        if (!StringUtils.hasText(text)) {
            return null;
        }
        try {
            if (text.contains("T") || text.endsWith("Z")) {
                return OffsetDateTime.parse(text.replace(" ", "T")).withOffsetSameInstant(ZoneOffset.UTC);
            }
            return LocalDateTime.parse(text, GMT_FMT).atOffset(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private List<String> stringList(Object value) {
        List<String> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && StringUtils.hasText(String.valueOf(item))) {
                    result.add(String.valueOf(item).trim());
                }
            }
        }
        return result;
    }

    private List<Integer> intList(Object value) {
        List<Integer> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                int parsed = intValue(item, -1);
                if (parsed >= 0) {
                    result.add(parsed);
                }
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> mapList(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    result.add((Map<String, Object>) map);
                }
            }
        }
        return result;
    }

    private static int intValue(Object value, int defaultValue) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (Exception e) {
            return defaultValue;
        }
    }

    private static boolean boolValue(Object value, boolean defaultValue) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value == null) {
            return defaultValue;
        }
        String text = String.valueOf(value).trim();
        if ("true".equalsIgnoreCase(text)) {
            return true;
        }
        if ("false".equalsIgnoreCase(text)) {
            return false;
        }
        return defaultValue;
    }

    private static String firstText(Object first, String fallback) {
        String value = stringValue(first).trim();
        return StringUtils.hasText(value) ? value : nullToEmpty(fallback);
    }

    private static Map<String, Object> failure(String target, String errorCode, String errorMessage) {
        Map<String, Object> failure = new LinkedHashMap<>();
        failure.put("target", target);
        failure.put("errorCode", errorCode);
        failure.put("errorMessage", truncate(errorMessage, 300));
        return failure;
    }

    private static String errorCode(Exception e) {
        return e instanceof BizException be ? be.getErrorCode() : ErrorCode.FEISHU_API_ERROR.getCode();
    }

    private static String errorMessage(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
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

    /** 日程优先级归一：仅接受 LOW/MEDIUM/HIGH/URGENT，缺省、空或非法值回落 MEDIUM。 */
    private static String normalizeSchedulePriority(Object value) {
        String raw = value == null ? "" : String.valueOf(value).trim().toUpperCase(Locale.ROOT);
        if ("LOW".equals(raw) || "MEDIUM".equals(raw) || "HIGH".equals(raw) || "URGENT".equals(raw)) {
            return raw;
        }
        return "MEDIUM";
    }

    private static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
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

        static ExecutionOutcome failWithResult(String errorCode, String errorMessage, String userTip,
                                               Map<String, Object> result) {
            Map<String, Object> merged = new LinkedHashMap<>();
            merged.put("success", false);
            merged.put("errorCode", errorCode);
            merged.put("errorMessage", errorMessage);
            merged.put("userTip", userTip);
            if (result != null) {
                merged.putAll(result);
            }
            return new ExecutionOutcome(false, errorCode, errorMessage, userTip, merged);
        }
    }
}
