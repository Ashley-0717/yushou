package com.yushou.api.confirmation.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.knowledge.service.KbIndexService;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort;
import com.yushou.api.modules.feishu.port.FeishuTaskPort;
import com.yushou.api.task.service.TaskExecutionService;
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
import com.yushou.model.entity.MeetingMinute;
import com.yushou.model.entity.Notification;
import com.yushou.model.entity.Schedule;
import com.yushou.model.entity.Task;
import com.yushou.model.entity.UserIdentity;
import com.yushou.model.entity.WorkItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 6.2 确认单执行器单测：CALENDAR_CREATE/UPDATE/DELETE、WORK_ITEM_SYNC、MINUTES_DISTRIBUTE 的成功/失败回写。
 */
class ConfirmationExecutionServiceImplTest {

    private static final long TENANT_ID = 100L;
    private static final long CONFIRMATION_ID = 9001L;
    private static final long REQUESTED_BY = 200L;

    private ConfirmationMapper confirmationMapper;
    private TaskMapper taskMapper;
    private TaskStepMapper stepMapper;
    private TaskExecutionService taskExecution;
    private ScheduleMapper scheduleMapper;
    private WorkItemMapper workItemMapper;
    private MeetingMinuteMapper minuteMapper;
    private UserIdentityMapper identityMapper;
    private UserDirectoryPort userDirectoryPort;
    private NotificationMapper notificationMapper;
    private FeishuCalendarPort calendarPort;
    private FeishuTaskPort taskPort;
    private DocumentMapper documentMapper;
    private DocumentSummaryMapper documentSummaryMapper;
    private KnowledgeBaseDocumentMapper linkMapper;
    private DocumentChunkMapper chunkMapper;
    private KnowledgeBaseMapper kbMapper;
    private ConfirmationExecutionServiceImpl service;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<Runnable> submitted = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        confirmationMapper = mock(ConfirmationMapper.class);
        taskMapper = mock(TaskMapper.class);
        stepMapper = mock(TaskStepMapper.class);
        taskExecution = mock(TaskExecutionService.class);
        documentMapper = mock(DocumentMapper.class);
        documentSummaryMapper = mock(DocumentSummaryMapper.class);
        linkMapper = mock(KnowledgeBaseDocumentMapper.class);
        chunkMapper = mock(DocumentChunkMapper.class);
        kbMapper = mock(KnowledgeBaseMapper.class);
        KbIndexService indexService = mock(KbIndexService.class);
        AuditService audit = mock(AuditService.class);
        scheduleMapper = mock(ScheduleMapper.class);
        workItemMapper = mock(WorkItemMapper.class);
        minuteMapper = mock(MeetingMinuteMapper.class);
        identityMapper = mock(UserIdentityMapper.class);
        userDirectoryPort = mock(UserDirectoryPort.class);
        notificationMapper = mock(NotificationMapper.class);
        calendarPort = mock(FeishuCalendarPort.class);
        taskPort = mock(FeishuTaskPort.class);
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        submitted.set(null);
        doAnswer(inv -> {
            submitted.set(inv.getArgument(0));
            return null;
        }).when(executor).execute(any(Runnable.class));

        service = new ConfirmationExecutionServiceImpl(confirmationMapper, taskMapper, stepMapper, taskExecution,
                documentMapper, documentSummaryMapper, linkMapper, chunkMapper, kbMapper, indexService, audit,
                objectMapper, executor,
                scheduleMapper, workItemMapper, minuteMapper, identityMapper, userDirectoryPort,
                notificationMapper, calendarPort, taskPort);

        when(confirmationMapper.finishExecution(anyLong(), anyLong(), anyString(), anyString())).thenReturn(1);
        when(userDirectoryPort.findById(eq(String.valueOf(TENANT_ID)), eq(String.valueOf(REQUESTED_BY))))
                .thenReturn(Optional.of(new UserDirectoryPort.UserInfo(String.valueOf(REQUESTED_BY),
                        String.valueOf(TENANT_ID), "林晓彤", "a@example.com", "300", "ACTIVE")));
    }

    private Confirmation confirmation(String type, Map<String, Object> payload) {
        Confirmation c = new Confirmation();
        c.setId(CONFIRMATION_ID);
        c.setTenantId(TENANT_ID);
        c.setConfirmationType(type);
        c.setRequestedBy(REQUESTED_BY);
        c.setStatus("EXECUTING");
        c.setTitle("测试确认单");
        try {
            c.setPayload(objectMapper.writeValueAsString(payload));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        when(confirmationMapper.selectCenterById(CONFIRMATION_ID, TENANT_ID)).thenReturn(c);
        return c;
    }

    private String runAndCaptureResult(String expectedStatus) {
        assertThat(submitted.get()).isNotNull();
        submitted.get().run();
        ArgumentCaptor<String> resultCaptor = ArgumentCaptor.forClass(String.class);
        verify(confirmationMapper).finishExecution(eq(CONFIRMATION_ID), eq(TENANT_ID), eq(expectedStatus),
                resultCaptor.capture());
        return resultCaptor.getValue();
    }

    @Test
    void calendarCreate_success_insertsScheduleWithExternalEventId() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", "5001");
        payload.put("title", "周会");
        payload.put("startTime", "2026-12-26 07:00:00");
        payload.put("endTime", "2026-12-26 08:00:00");
        payload.put("location", "会议室A");
        payload.put("roomId", "");
        payload.put("attendeeUserIds", List.of("3001"));
        payload.put("reminderMinutes", List.of(15));
        confirmation("CALENDAR_CREATE", payload);
        when(calendarPort.createEvent(any())).thenReturn(new FeishuCalendarPort.CreatedEvent("evt_1", ""));
        when(scheduleMapper.selectBySourceDraftId(TENANT_ID, 5001L)).thenReturn(null);
        when(userDirectoryPort.findByIds(eq(String.valueOf(TENANT_ID)), any()))
                .thenReturn(List.of(new UserDirectoryPort.UserInfo("3001", String.valueOf(TENANT_ID),
                        "张三", "z@example.com", "300", "ACTIVE")));

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, "trace-1");
        String result = runAndCaptureResult("EXECUTED");

        ArgumentCaptor<Schedule> scheduleCaptor = ArgumentCaptor.forClass(Schedule.class);
        verify(scheduleMapper).insertSchedule(scheduleCaptor.capture());
        Schedule saved = scheduleCaptor.getValue();
        assertThat(saved.getExternalEventId()).isEqualTo("evt_1");
        assertThat(saved.getSyncStatus()).isEqualTo("SYNCED");
        assertThat(saved.getSourceDraftId()).isEqualTo(5001L);
        assertThat(saved.getOrganizerId()).isEqualTo(REQUESTED_BY);
        assertThat(saved.getOrganizerName()).isEqualTo("林晓彤");
        assertThat(saved.getAttendees()).contains("3001").contains("张三").contains("INVITED");
        assertThat(saved.getReminderMinutes()).isEqualTo("[15]");
        assertThat(result).contains("evt_1").contains("SYNCED");

        ArgumentCaptor<FeishuCalendarPort.CreateEventCommand> cmdCaptor =
                ArgumentCaptor.forClass(FeishuCalendarPort.CreateEventCommand.class);
        verify(calendarPort).createEvent(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().idempotencyKey()).isEqualTo("confirmation-" + CONFIRMATION_ID);
    }

    @Test
    void calendarCreate_idempotentReplayUpdatesExistingSchedule() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", "5001");
        payload.put("title", "周会");
        payload.put("startTime", "2026-12-26 07:00:00");
        payload.put("endTime", "2026-12-26 08:00:00");
        confirmation("CALENDAR_CREATE", payload);
        when(calendarPort.createEvent(any())).thenReturn(new FeishuCalendarPort.CreatedEvent("evt_1", ""));
        Schedule existing = new Schedule();
        existing.setId(7001L);
        when(scheduleMapper.selectBySourceDraftId(TENANT_ID, 5001L)).thenReturn(existing);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        verify(scheduleMapper, never()).insertSchedule(any());
        verify(scheduleMapper).markCreatedSynced(eq(7001L), eq(TENANT_ID), eq("evt_1"),
                eq("MEDIUM"), eq(""), any());
    }

    @Test
    void calendarUpdate_success_writesBackSchedule() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", "7001");
        payload.put("title", "周会（改）");
        payload.put("startTime", "2026-12-26 09:00:00");
        payload.put("endTime", "2026-12-26 10:00:00");
        payload.put("location", "会议室B");
        payload.put("attendeeUserIds", List.of("3001"));
        payload.put("reminderMinutes", List.of(5));
        payload.put("externalEventId", "evt_1");
        confirmation("CALENDAR_UPDATE", payload);
        Schedule existing = new Schedule();
        existing.setId(7001L);
        existing.setExternalEventId("evt_1");
        existing.setStatus("ACTIVE");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(existing);
        when(calendarPort.updateEvent(any())).thenReturn(new FeishuCalendarPort.UpdatedEvent("evt_1", true));
        when(scheduleMapper.updateFromConfirmation(any(), any())).thenReturn(1);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        String result = runAndCaptureResult("EXECUTED");

        ArgumentCaptor<Schedule> captor = ArgumentCaptor.forClass(Schedule.class);
        verify(scheduleMapper).updateFromConfirmation(captor.capture(), any());
        assertThat(captor.getValue().getTitle()).isEqualTo("周会（改）");
        assertThat(captor.getValue().getExternalEventId()).isEqualTo("evt_1");
        assertThat(result).contains("updated").contains("true");
    }

    @Test
    void calendarCreate_persistsPriorityAndDescriptionFromPayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", "5001");
        payload.put("title", "周会");
        payload.put("startTime", "2026-12-26 07:00:00");
        payload.put("endTime", "2026-12-26 08:00:00");
        payload.put("priority", "HIGH");
        payload.put("description", "请提前准备周报");
        confirmation("CALENDAR_CREATE", payload);
        when(calendarPort.createEvent(any())).thenReturn(new FeishuCalendarPort.CreatedEvent("evt_1", ""));
        when(scheduleMapper.selectBySourceDraftId(TENANT_ID, 5001L)).thenReturn(null);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, "trace-1");
        runAndCaptureResult("EXECUTED");

        ArgumentCaptor<Schedule> scheduleCaptor = ArgumentCaptor.forClass(Schedule.class);
        verify(scheduleMapper).insertSchedule(scheduleCaptor.capture());
        assertThat(scheduleCaptor.getValue().getPriority()).isEqualTo("HIGH");
        assertThat(scheduleCaptor.getValue().getDescription()).isEqualTo("请提前准备周报");
    }

    @Test
    void calendarCreate_invalidPriorityFallsBackToMedium() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", "5001");
        payload.put("title", "周会");
        payload.put("startTime", "2026-12-26 07:00:00");
        payload.put("endTime", "2026-12-26 08:00:00");
        payload.put("priority", "UNKNOWN");
        confirmation("CALENDAR_CREATE", payload);
        when(calendarPort.createEvent(any())).thenReturn(new FeishuCalendarPort.CreatedEvent("evt_1", ""));
        when(scheduleMapper.selectBySourceDraftId(TENANT_ID, 5001L)).thenReturn(null);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        ArgumentCaptor<Schedule> scheduleCaptor = ArgumentCaptor.forClass(Schedule.class);
        verify(scheduleMapper).insertSchedule(scheduleCaptor.capture());
        assertThat(scheduleCaptor.getValue().getPriority()).isEqualTo("MEDIUM");
        assertThat(scheduleCaptor.getValue().getDescription()).isEmpty();
    }

    @Test
    void calendarCreate_idempotentReplayWritesPriorityAndDescription() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", "5001");
        payload.put("title", "周会");
        payload.put("startTime", "2026-12-26 07:00:00");
        payload.put("endTime", "2026-12-26 08:00:00");
        payload.put("priority", "URGENT");
        payload.put("description", "重放描述");
        confirmation("CALENDAR_CREATE", payload);
        when(calendarPort.createEvent(any())).thenReturn(new FeishuCalendarPort.CreatedEvent("evt_1", ""));
        Schedule existing = new Schedule();
        existing.setId(7001L);
        when(scheduleMapper.selectBySourceDraftId(TENANT_ID, 5001L)).thenReturn(existing);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        verify(scheduleMapper).markCreatedSynced(eq(7001L), eq(TENANT_ID), eq("evt_1"),
                eq("URGENT"), eq("重放描述"), any());
    }

    @Test
    void calendarUpdate_writesBackPriorityAndDescription() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", "7001");
        payload.put("title", "周会（改）");
        payload.put("startTime", "2026-12-26 09:00:00");
        payload.put("endTime", "2026-12-26 10:00:00");
        payload.put("priority", "LOW");
        payload.put("description", "更新后的描述");
        payload.put("externalEventId", "evt_1");
        confirmation("CALENDAR_UPDATE", payload);
        Schedule existing = new Schedule();
        existing.setId(7001L);
        existing.setExternalEventId("evt_1");
        existing.setStatus("ACTIVE");
        existing.setPriority("HIGH");
        existing.setDescription("原描述");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(existing);
        when(calendarPort.updateEvent(any())).thenReturn(new FeishuCalendarPort.UpdatedEvent("evt_1", true));
        when(scheduleMapper.updateFromConfirmation(any(), any())).thenReturn(1);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        ArgumentCaptor<Schedule> captor = ArgumentCaptor.forClass(Schedule.class);
        verify(scheduleMapper).updateFromConfirmation(captor.capture(), any());
        assertThat(captor.getValue().getPriority()).isEqualTo("LOW");
        assertThat(captor.getValue().getDescription()).isEqualTo("更新后的描述");
    }

    @Test
    void calendarUpdate_withoutPriorityOrDescriptionKeepsExistingValues() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", "7001");
        payload.put("title", "周会（只改标题）");
        payload.put("startTime", "2026-12-26 09:00:00");
        payload.put("endTime", "2026-12-26 10:00:00");
        payload.put("externalEventId", "evt_1");
        confirmation("CALENDAR_UPDATE", payload);
        Schedule existing = new Schedule();
        existing.setId(7001L);
        existing.setExternalEventId("evt_1");
        existing.setStatus("ACTIVE");
        existing.setPriority("HIGH");
        existing.setDescription("原描述");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(existing);
        when(calendarPort.updateEvent(any())).thenReturn(new FeishuCalendarPort.UpdatedEvent("evt_1", true));
        when(scheduleMapper.updateFromConfirmation(any(), any())).thenReturn(1);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        ArgumentCaptor<Schedule> captor = ArgumentCaptor.forClass(Schedule.class);
        verify(scheduleMapper).updateFromConfirmation(captor.capture(), any());
        assertThat(captor.getValue().getPriority()).isEqualTo("HIGH");
        assertThat(captor.getValue().getDescription()).isEqualTo("原描述");
    }

    @Test
    void calendarUpdate_feishuFailure_marksSyncFailedAndConfirmationFailed() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", "7001");
        payload.put("externalEventId", "evt_1");
        payload.put("title", "周会");
        payload.put("startTime", "2026-12-26 09:00:00");
        payload.put("endTime", "2026-12-26 10:00:00");
        confirmation("CALENDAR_UPDATE", payload);
        Schedule existing = new Schedule();
        existing.setId(7001L);
        existing.setExternalEventId("evt_1");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(existing);
        when(calendarPort.updateEvent(any())).thenThrow(
                new BizException(ErrorCode.FEISHU_API_ERROR, "feishu down"));

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        String result = runAndCaptureResult("FAILED");

        verify(scheduleMapper).markSyncFailed(eq(7001L), eq(TENANT_ID), any());
        assertThat(result).contains("C0201");
    }

    @Test
    void calendarDelete_success_marksCancelled() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", "7001");
        payload.put("externalEventId", "evt_1");
        confirmation("CALENDAR_DELETE", payload);
        Schedule existing = new Schedule();
        existing.setId(7001L);
        existing.setStatus("ACTIVE");
        existing.setExternalEventId("evt_1");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(existing);
        when(calendarPort.deleteEvent(eq("evt_1"), anyString()))
                .thenReturn(new FeishuCalendarPort.DeletedEvent("evt_1", true));

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        String result = runAndCaptureResult("EXECUTED");

        verify(scheduleMapper).markCancelled(eq(7001L), eq(TENANT_ID), any());
        assertThat(result).contains("cancelled").contains("true");
    }

    @Test
    void workItemSync_partialFailure_writesBackAndReportsFailures() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("workItemIds", List.of("8001", "8002"));
        payload.put("items", List.of(Map.of("workItemId", "8001"), Map.of("workItemId", "8002")));
        confirmation("WORK_ITEM_SYNC", payload);
        WorkItem first = new WorkItem();
        first.setId(8001L);
        first.setTenantId(TENANT_ID);
        first.setTitle("待办一");
        first.setStatus("TODO");
        first.setPriority("MEDIUM");
        WorkItem second = new WorkItem();
        second.setId(8002L);
        second.setTenantId(TENANT_ID);
        second.setTitle("待办二");
        second.setStatus("TODO");
        second.setPriority("HIGH");
        when(workItemMapper.selectByIdAndTenant(8001L, TENANT_ID)).thenReturn(first);
        when(workItemMapper.selectByIdAndTenant(8002L, TENANT_ID)).thenReturn(second);
        when(taskPort.createTask(any()))
                .thenReturn(new FeishuTaskPort.CreatedTask("mock_task_1"))
                .thenThrow(new BizException(ErrorCode.FEISHU_API_ERROR, "feishu task failed"));

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        String result = runAndCaptureResult("FAILED");

        verify(workItemMapper).updateSyncResult(eq(8001L), eq(TENANT_ID), eq("mock_task_1"),
                eq("SYNCED"), any());
        verify(workItemMapper).updateSyncResult(eq(8002L), eq(TENANT_ID), eq(""),
                eq("SYNC_FAILED"), any());
        assertThat(result).contains("failures").contains("C0201").contains("8002");
    }

    @Test
    void minutesDistribute_success_createsWorkItemsAndConfirmsMinute() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("meetingId", "6001");
        payload.put("meetingTitle", "季度复盘");
        payload.put("minutesId", "6101");
        payload.put("minutesVersion", 2);
        payload.put("summary", "本次会议总结");
        payload.put("keyPoints", List.of("目标已对齐"));
        payload.put("actionItems", List.of(Map.of("title", "输出需求清单", "ownerName", "张三",
                "priority", "HIGH", "description", "整理需求")));
        payload.put("createWorkItems", true);
        payload.put("message", "请查收");
        confirmation("MINUTES_DISTRIBUTE", payload);

        MeetingMinute minute = new MeetingMinute();
        minute.setId(6101L);
        minute.setTenantId(TENANT_ID);
        minute.setVersion(2);
        when(minuteMapper.selectMinuteById(TENANT_ID, 6101L)).thenReturn(minute);
        when(workItemMapper.selectList(any())).thenReturn(new ArrayList<>());

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        String result = runAndCaptureResult("EXECUTED");

        ArgumentCaptor<WorkItem> itemCaptor = ArgumentCaptor.forClass(WorkItem.class);
        verify(workItemMapper).insertWorkItem(itemCaptor.capture());
        assertThat(itemCaptor.getValue().getTitle()).isEqualTo("输出需求清单");
        assertThat(itemCaptor.getValue().getSourceType()).isEqualTo("MEETING_MINUTES");
        assertThat(itemCaptor.getValue().getSourceId()).isEqualTo(6001L);
        assertThat(itemCaptor.getValue().getPriority()).isEqualTo("HIGH");
        verify(minuteMapper).markConfirmed(eq(6101L), eq(TENANT_ID), eq(REQUESTED_BY), eq("林晓彤"), any());
        assertThat(result).contains("CONFIRMED").contains("workItems");
        assertThat(result).doesNotContain("sentRecipients").doesNotContain("feishuTasksSynced");
    }

    @Test
    void minutesDistribute_multipleOwnersCreatesOneWorkItemPerOwner() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("meetingId", "6001");
        payload.put("minutesId", "6101");
        payload.put("minutesVersion", 2);
        payload.put("actionItems", List.of(Map.of("title", "输出需求清单",
                "ownerIds", List.of("3001", "3002"), "ownerNames", List.of("张三", "赵六"),
                "priority", "HIGH")));
        payload.put("createWorkItems", true);
        confirmation("MINUTES_DISTRIBUTE", payload);

        MeetingMinute minute = new MeetingMinute();
        minute.setId(6101L);
        minute.setTenantId(TENANT_ID);
        minute.setVersion(2);
        when(minuteMapper.selectMinuteById(TENANT_ID, 6101L)).thenReturn(minute);
        when(workItemMapper.selectList(any())).thenReturn(new ArrayList<>());

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        ArgumentCaptor<WorkItem> captor = ArgumentCaptor.forClass(WorkItem.class);
        verify(workItemMapper, times(2)).insertWorkItem(captor.capture());
        assertThat(captor.getAllValues()).extracting(WorkItem::getOwnerName).containsExactly("张三", "赵六");
        assertThat(captor.getAllValues()).extracting(WorkItem::getOwnerId).containsExactly(3001L, 3002L);
    }

    @Test
    void minutesDistribute_fillsOwnerOnExistingUnassignedWorkItem() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("meetingId", "6001");
        payload.put("minutesId", "6101");
        payload.put("minutesVersion", 2);
        payload.put("actionItems", List.of(Map.of("title", "输出需求清单",
                "ownerId", "3001", "ownerName", "张三", "priority", "HIGH")));
        payload.put("createWorkItems", true);
        confirmation("MINUTES_DISTRIBUTE", payload);

        MeetingMinute minute = new MeetingMinute();
        minute.setId(6101L);
        minute.setTenantId(TENANT_ID);
        minute.setVersion(2);
        when(minuteMapper.selectMinuteById(TENANT_ID, 6101L)).thenReturn(minute);
        WorkItem legacy = new WorkItem();
        legacy.setId(6201L);
        legacy.setTitle("输出需求清单");
        legacy.setOwnerId(null);
        legacy.setOwnerName("");
        when(workItemMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(legacy)));

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        verify(workItemMapper, never()).insertWorkItem(any());
        ArgumentCaptor<WorkItem> patch = ArgumentCaptor.forClass(WorkItem.class);
        verify(workItemMapper).updateById(patch.capture());
        assertThat(patch.getValue().getId()).isEqualTo(6201L);
        assertThat(patch.getValue().getOwnerId()).isEqualTo(3001L);
        assertThat(patch.getValue().getOwnerName()).isEqualTo("张三");
    }

    @Test
    void minutesDistribute_resolvesOwnerByNameWhenIdMissing() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("meetingId", "6001");
        payload.put("minutesId", "6101");
        payload.put("minutesVersion", 2);
        payload.put("actionItems", List.of(Map.of("title", "输出需求清单",
                "ownerName", "张三", "priority", "HIGH")));
        payload.put("createWorkItems", true);
        confirmation("MINUTES_DISTRIBUTE", payload);

        MeetingMinute minute = new MeetingMinute();
        minute.setId(6101L);
        minute.setTenantId(TENANT_ID);
        minute.setVersion(2);
        when(minuteMapper.selectMinuteById(TENANT_ID, 6101L)).thenReturn(minute);
        when(workItemMapper.selectList(any())).thenReturn(new ArrayList<>());
        UserDirectoryPort.UserInfo user = new UserDirectoryPort.UserInfo(
                "3001", String.valueOf(TENANT_ID), "张三", "", "D1", "ACTIVE");
        when(userDirectoryPort.resolveByTokens(eq(String.valueOf(TENANT_ID)), any()))
                .thenReturn(List.of(UserDirectoryPort.UserMatch.matched("张三", user)));
        when(userDirectoryPort.findById(String.valueOf(TENANT_ID), "3001"))
                .thenReturn(Optional.of(user));

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        ArgumentCaptor<WorkItem> captor = ArgumentCaptor.forClass(WorkItem.class);
        verify(workItemMapper).insertWorkItem(captor.capture());
        assertThat(captor.getValue().getOwnerId()).isEqualTo(3001L);
        assertThat(captor.getValue().getOwnerName()).isEqualTo("张三");
    }

    // ===================== 日程邀请：飞书 open_id 映射 + 平台待确认邀请 =====================

    private UserIdentity feishuIdentity(long userId, String openId) {
        UserIdentity identity = new UserIdentity();
        identity.setUserId(userId);
        identity.setTenantId(TENANT_ID);
        identity.setProvider("FEISHU");
        identity.setOpenId(openId);
        return identity;
    }

    private Schedule scheduleWithAttendees(String attendees) {
        Schedule schedule = new Schedule();
        schedule.setId(7001L);
        schedule.setTenantId(TENANT_ID);
        schedule.setStatus("ACTIVE");
        schedule.setOrganizerId(REQUESTED_BY);
        schedule.setOrganizerName("林晓彤");
        schedule.setAttendees(attendees);
        return schedule;
    }

    @Test
    void calendarCreate_mapsAttendeesToFeishuOpenIdAndCreatesPlatformInvitations() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", "5001");
        payload.put("title", "周会");
        payload.put("startTime", "2026-12-26 07:00:00");
        payload.put("endTime", "2026-12-26 08:00:00");
        payload.put("location", "会议室A");
        payload.put("attendeeUserIds", List.of("3001", "3002"));
        payload.put("reminderMinutes", List.of(15));
        confirmation("CALENDAR_CREATE", payload);
        when(calendarPort.createEvent(any())).thenReturn(new FeishuCalendarPort.CreatedEvent("evt_1", ""));
        when(scheduleMapper.selectBySourceDraftId(TENANT_ID, 5001L)).thenReturn(null);
        when(identityMapper.selectOne(any())).thenReturn(feishuIdentity(3001L, "ou_3001"),
                feishuIdentity(3002L, "ou_3002"));

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, "trace-1");
        runAndCaptureResult("EXECUTED");

        // 飞书日历必须收到 open_id，而不是平台 userId
        ArgumentCaptor<FeishuCalendarPort.CreateEventCommand> cmdCaptor =
                ArgumentCaptor.forClass(FeishuCalendarPort.CreateEventCommand.class);
        verify(calendarPort).createEvent(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().attendeeUserIds()).containsExactly("ou_3001", "ou_3002");

        // 平台 schedule.attendees 仍保存平台 userId（用于可见性与详情展示）
        ArgumentCaptor<Schedule> scheduleCaptor = ArgumentCaptor.forClass(Schedule.class);
        verify(scheduleMapper).insertSchedule(scheduleCaptor.capture());
        Schedule saved = scheduleCaptor.getValue();
        assertThat(saved.getAttendees()).contains("\"userId\":\"3001\"").contains("\"userId\":\"3002\"")
                .doesNotContain("ou_");

        // 为每位参会生成员生成待我确认邀请
        ArgumentCaptor<Long> requestedByCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(confirmationMapper, org.mockito.Mockito.times(2)).insertCalendarInvite(anyLong(), eq(TENANT_ID),
                requestedByCaptor.capture(), anyString(), anyString(), payloadCaptor.capture(), any());
        assertThat(requestedByCaptor.getAllValues()).containsExactlyInAnyOrder(3001L, 3002L);
        assertThat(payloadCaptor.getAllValues()).allMatch(p -> p.contains(String.valueOf(saved.getId())));

        // 邀请同时写入站内通知（右上角消息通知）
        ArgumentCaptor<Notification> notificationCaptor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper, org.mockito.Mockito.times(2)).insert(notificationCaptor.capture());
        List<Notification> notifications = notificationCaptor.getAllValues();
        assertThat(notifications).extracting(Notification::getUserId).containsExactlyInAnyOrder(3001L, 3002L);
        assertThat(notifications).allSatisfy(n -> {
            assertThat(n.getMessageType()).isEqualTo("CONFIRM_REQUIRED");
            assertThat(n.getBizType()).isEqualTo("SCHEDULE");
            assertThat(n.getBizId()).isEqualTo(saved.getId());
            assertThat(n.getTitle()).startsWith("日程邀请：");
            assertThat(n.getContent()).contains("请及时确认");
            assertThat(n.getReadStatus()).isEqualTo("UNREAD");
        });
    }

    @Test
    void calendarCreate_unboundAttendeeSkippedForFeishuAndOrganizerNotInvited() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", "5001");
        payload.put("title", "周会");
        payload.put("startTime", "2026-12-26 07:00:00");
        payload.put("endTime", "2026-12-26 08:00:00");
        payload.put("attendeeUserIds", List.of("200", "3001"));
        confirmation("CALENDAR_CREATE", payload);
        when(calendarPort.createEvent(any())).thenReturn(new FeishuCalendarPort.CreatedEvent("evt_1", ""));
        when(scheduleMapper.selectBySourceDraftId(TENANT_ID, 5001L)).thenReturn(null);
        when(identityMapper.selectOne(any())).thenReturn(null);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        ArgumentCaptor<FeishuCalendarPort.CreateEventCommand> cmdCaptor =
                ArgumentCaptor.forClass(FeishuCalendarPort.CreateEventCommand.class);
        verify(calendarPort).createEvent(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().attendeeUserIds()).isEmpty();

        // 组织者本人若出现在参会人中视为已接受；只给其他参会人发邀请
        ArgumentCaptor<Schedule> scheduleCaptor = ArgumentCaptor.forClass(Schedule.class);
        verify(scheduleMapper).insertSchedule(scheduleCaptor.capture());
        assertThat(scheduleCaptor.getValue().getAttendees())
                .contains("\"userId\":\"200\",\"name\":\"\",\"status\":\"ACCEPTED\"")
                .contains("\"userId\":\"3001\",\"name\":\"\",\"status\":\"INVITED\"");
        ArgumentCaptor<Long> requestedByCaptor = ArgumentCaptor.forClass(Long.class);
        verify(confirmationMapper).insertCalendarInvite(anyLong(), eq(TENANT_ID), requestedByCaptor.capture(),
                anyString(), anyString(), anyString(), any());
        assertThat(requestedByCaptor.getValue()).isEqualTo(3001L);
    }

    @Test
    void calendarCreate_skipsInvitationWhenAlreadyExists() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", "5001");
        payload.put("title", "周会");
        payload.put("startTime", "2026-12-26 07:00:00");
        payload.put("endTime", "2026-12-26 08:00:00");
        payload.put("attendeeUserIds", List.of("3001"));
        confirmation("CALENDAR_CREATE", payload);
        when(calendarPort.createEvent(any())).thenReturn(new FeishuCalendarPort.CreatedEvent("evt_1", ""));
        when(scheduleMapper.selectBySourceDraftId(TENANT_ID, 5001L)).thenReturn(null);
        when(confirmationMapper.countCalendarInvite(eq(TENANT_ID), eq(3001L), anyString())).thenReturn(1L);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        verify(confirmationMapper, never()).insertCalendarInvite(anyLong(), anyLong(), anyLong(),
                anyString(), anyString(), anyString(), any());
    }

    @Test
    void calendarUpdate_mapsAttendeesToOpenIdAndInvitesNewAttendees() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", "7001");
        payload.put("title", "周会（改）");
        payload.put("startTime", "2026-12-26 09:00:00");
        payload.put("endTime", "2026-12-26 10:00:00");
        payload.put("location", "会议室B");
        payload.put("attendeeUserIds", List.of("3002"));
        payload.put("reminderMinutes", List.of(5));
        payload.put("externalEventId", "evt_1");
        confirmation("CALENDAR_UPDATE", payload);
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(scheduleWithAttendees("[]"));
        when(identityMapper.selectOne(any())).thenReturn(feishuIdentity(3002L, "ou_3002"));
        when(calendarPort.updateEvent(any())).thenReturn(new FeishuCalendarPort.UpdatedEvent("evt_1", true));
        when(scheduleMapper.updateFromConfirmation(any(), any())).thenReturn(1);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        ArgumentCaptor<FeishuCalendarPort.UpdateEventCommand> cmdCaptor =
                ArgumentCaptor.forClass(FeishuCalendarPort.UpdateEventCommand.class);
        verify(calendarPort).updateEvent(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().attendeeUserIds()).containsExactly("ou_3002");
        verify(confirmationMapper).cancelPendingCalendarInvitesExcept(eq(TENANT_ID), eq("7001"), any());
        verify(confirmationMapper).insertCalendarInvite(anyLong(), eq(TENANT_ID), eq(3002L),
                anyString(), anyString(), anyString(), any());
    }

    @Test
    void calendarInvite_approveUpdatesAttendeeStatusToAccepted() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", "7001");
        confirmation("CALENDAR_INVITE", payload);
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(
                scheduleWithAttendees("[{\"userId\":\"200\",\"name\":\"林晓彤\",\"status\":\"INVITED\"}]"));
        when(scheduleMapper.updateAttendees(eq(7001L), eq(TENANT_ID), anyString(), any())).thenReturn(1);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        String result = runAndCaptureResult("EXECUTED");

        ArgumentCaptor<String> attendeesCaptor = ArgumentCaptor.forClass(String.class);
        verify(scheduleMapper).updateAttendees(eq(7001L), eq(TENANT_ID), attendeesCaptor.capture(), any());
        assertThat(attendeesCaptor.getValue()).contains("\"status\":\"ACCEPTED\"");
        assertThat(result).contains("ACCEPTED").contains("7001");
    }

    @Test
    void calendarInvite_rejectMarksAttendeeDeclined() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", "7001");
        confirmation("CALENDAR_INVITE", payload);
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(
                scheduleWithAttendees("[{\"userId\":\"200\",\"name\":\"林晓彤\",\"status\":\"INVITED\"}]"));
        when(scheduleMapper.updateAttendees(eq(7001L), eq(TENANT_ID), anyString(), any())).thenReturn(1);

        service.handleInvitationRejected(CONFIRMATION_ID, TENANT_ID);

        ArgumentCaptor<String> attendeesCaptor = ArgumentCaptor.forClass(String.class);
        verify(scheduleMapper).updateAttendees(eq(7001L), eq(TENANT_ID), attendeesCaptor.capture(), any());
        assertThat(attendeesCaptor.getValue()).contains("\"status\":\"DECLINED\"");
    }

    @Test
    void approvalSubmit_completesWaitingTaskAndKeepsResultSummary() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scene", "SCHEDULE_MANAGEMENT");
        payload.put("taskId", "8801");
        Confirmation c = confirmation("APPROVAL_SUBMIT", payload);
        c.setTaskId(8801L);
        Task task = new Task();
        task.setId(8801L);
        task.setTenantId(TENANT_ID);
        task.setStatus("WAITING_CONFIRM");
        task.setResultSummary("日程建议（待确认）：周会");
        task.setOutputRefs("{\"scene\":\"SCHEDULE_MANAGEMENT\"}");
        when(taskMapper.selectTaskById(8801L, TENANT_ID)).thenReturn(task);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        String result = runAndCaptureResult("EXECUTED");

        assertThat(result).contains("approved").contains("8801").contains("SCHEDULE_MANAGEMENT");
        verify(stepMapper).finishByConfirmationSuccess(eq(TENANT_ID), eq(CONFIRMATION_ID), anyString());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> refsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).completeTask(eq(8801L), eq(TENANT_ID), eq("日程建议（待确认）：周会"), refsCaptor.capture());
        assertThat(refsCaptor.getValue()).containsEntry("approved", true)
                .containsEntry("confirmationId", String.valueOf(CONFIRMATION_ID));
    }

    @Test
    void calendarDelete_cancelsPendingInvitations() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", "7001");
        payload.put("externalEventId", "evt_1");
        confirmation("CALENDAR_DELETE", payload);
        Schedule existing = new Schedule();
        existing.setId(7001L);
        existing.setTenantId(TENANT_ID);
        existing.setStatus("ACTIVE");
        existing.setExternalEventId("evt_1");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(existing);
        when(calendarPort.deleteEvent(eq("evt_1"), anyString()))
                .thenReturn(new FeishuCalendarPort.DeletedEvent("evt_1", true));

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, null);
        runAndCaptureResult("EXECUTED");

        verify(confirmationMapper).cancelPendingCalendarInvites(TENANT_ID, "7001");
    }

    @Test
    void documentBatchDelete_deletesAllDocumentsInSingleConfirmation() {
        Document first = new Document();
        first.setId(11L);
        first.setTenantId(TENANT_ID);
        first.setName("合同A.docx");
        Document second = new Document();
        second.setId(12L);
        second.setTenantId(TENANT_ID);
        second.setName("合同B.docx");
        when(documentMapper.selectAny(11L, TENANT_ID)).thenReturn(first);
        when(documentMapper.selectAny(12L, TENANT_ID)).thenReturn(second);
        when(linkMapper.selectActiveKbIdsByDocument(TENANT_ID, 11L)).thenReturn(List.of());
        when(linkMapper.selectActiveKbIdsByDocument(TENANT_ID, 12L)).thenReturn(List.of());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentIds", List.of("11", "12"));
        confirmation("DOCUMENT_DELETE", payload);

        service.executeAsync(CONFIRMATION_ID, TENANT_ID, "trace-batch");
        String result = runAndCaptureResult("EXECUTED");

        verify(documentMapper).softDelete(11L, TENANT_ID);
        verify(documentMapper).softDelete(12L, TENANT_ID);
        verify(documentSummaryMapper).deleteByDocument(TENANT_ID, 11L);
        verify(documentSummaryMapper).deleteByDocument(TENANT_ID, 12L);
        assertThat(result).contains("\"deletedCount\":2");
    }
}
