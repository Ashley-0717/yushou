package com.yushou.api.modules.schedule.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.dto.PreferencesResponse;
import com.yushou.api.auth.service.PreferenceService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.AuditPort;
import com.yushou.api.modules.common.port.ConfirmationPort;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort;
import com.yushou.api.modules.schedule.dto.CreateMeetingRoomRequest;
import com.yushou.api.modules.schedule.dto.CreateScheduleDraftRequest;
import com.yushou.api.modules.schedule.dto.CreateScheduleRequest;
import com.yushou.api.modules.schedule.dto.FreeBusyQuery;
import com.yushou.api.modules.schedule.dto.RoomAvailabilityQuery;
import com.yushou.api.modules.schedule.dto.ScheduleListQuery;
import com.yushou.api.modules.schedule.dto.UpdateScheduleDraftRequest;
import com.yushou.api.modules.schedule.dto.UpdateScheduleRequest;
import com.yushou.api.modules.schedule.support.ScheduleTextParser;
import com.yushou.api.modules.schedule.vo.CalendarScheduleItemVO;
import com.yushou.api.modules.schedule.vo.FreeBusyUserVO;
import com.yushou.api.modules.schedule.vo.FreeBusyVO;
import com.yushou.api.modules.schedule.vo.RoomAvailabilityVO;
import com.yushou.api.modules.schedule.vo.ScheduleAlternativeVO;
import com.yushou.api.modules.schedule.vo.ScheduleAttendeeVO;
import com.yushou.api.modules.schedule.vo.ScheduleCalendarVO;
import com.yushou.api.modules.schedule.vo.ScheduleConflictVO;
import com.yushou.api.modules.schedule.vo.ScheduleDraftAttendeeVO;
import com.yushou.api.modules.schedule.vo.ScheduleDraftVO;
import com.yushou.api.modules.schedule.vo.ScheduleVO;
import com.yushou.api.modules.support.ContractTestSupport;
import com.yushou.api.support.RoleBasedDataScope;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.MeetingMapper;
import com.yushou.mapper.MeetingRoomMapper;
import com.yushou.mapper.ScheduleDraftMapper;
import com.yushou.mapper.ScheduleMapper;
import com.yushou.mapper.condition.ScheduleCalendarCondition;
import com.yushou.mapper.condition.ScheduleListCondition;
import com.yushou.mapper.condition.ScheduleOverlapQuery;
import com.yushou.model.entity.MeetingRoom;
import com.yushou.model.entity.Schedule;
import com.yushou.model.entity.ScheduleDraft;
import com.yushou.model.enums.ConfirmationConfirmationType;
import com.yushou.model.enums.ConfirmationRiskLevel;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 第十一章日程管理（11.1~11.9）业务单测：Mapper 与外部端口全部 Mockito 桩，
 * 覆盖解析结果合并、草稿状态机、乐观锁、冲突检测（内部日程 + 飞书忙闲）、候选时间筛选、
 * 确认单载荷与可编辑字段、忙闲查询/缓存/失败降级、会议室未接入占位。
 */
class ScheduleServiceImplTest {

    private static final long TENANT_ID = 1938471029384750000L;
    private static final long USER_ID = 1938471029384751001L;
    private static final long ATTENDEE_ID = 1938471029384751008L;
    private static final long ATTENDEE2_ID = 1938471029384751009L;
    private static final long OTHER_USER_ID = 1938471029384751099L;
    private static final String TENANT = String.valueOf(TENANT_ID);
    private static final String USER = String.valueOf(USER_ID);
    private static final String ATTENDEE = String.valueOf(ATTENDEE_ID);
    private static final String ATTENDEE2 = String.valueOf(ATTENDEE2_ID);
    private static final String OTHER = String.valueOf(OTHER_USER_ID);

    /** 固定当前时刻：2026-12-25 14:00:00（Asia/Shanghai），即 06:00 UTC */
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 25, 6, 0, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime DEC30_START = OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime DEC30_END = OffsetDateTime.of(2026, 12, 30, 7, 0, 0, 0, ZoneOffset.UTC);
    private static final String DRAFT_ATTENDEES_JSON = """
            [{"userId":"1938471029384751008","name":"陈默","email":"chenmo@example.com","busyFlag":false,"matchedFlag":true}]
            """;
    private static final String SCHEDULE_ATTENDEES_JSON = """
            [{"userId":"1938471029384751008","name":"陈默","status":"ACCEPTED"}]
            """;

    private ScheduleMapper scheduleMapper;
    private ScheduleDraftMapper draftMapper;
    private FeishuCalendarPort feishuCalendarPort;
    private UserDirectoryPort userDirectoryPort;
    private ConfirmationPort confirmationPort;
    private AuditPort auditPort;
    private ScheduleTextParser textParser;
    private ObjectMapper objectMapper;
    private MeetingMapper meetingMapper;
    private MeetingRoomMapper meetingRoomMapper;
    private PreferenceService preferenceService;
    private ScheduleServiceImpl service;

    @BeforeEach
    void setUp() {
        scheduleMapper = mock(ScheduleMapper.class);
        draftMapper = mock(ScheduleDraftMapper.class);
        feishuCalendarPort = mock(FeishuCalendarPort.class);
        userDirectoryPort = mock(UserDirectoryPort.class);
        confirmationPort = mock(ConfirmationPort.class);
        auditPort = mock(AuditPort.class);
        textParser = mock(ScheduleTextParser.class);
        objectMapper = ContractTestSupport.objectMapper();
        meetingMapper = mock(MeetingMapper.class);
        meetingRoomMapper = mock(MeetingRoomMapper.class);
        preferenceService = mock(PreferenceService.class);
        service = spy(new ScheduleServiceImpl(scheduleMapper, draftMapper, feishuCalendarPort,
                userDirectoryPort, confirmationPort, auditPort, textParser, objectMapper,
                meetingMapper, meetingRoomMapper, preferenceService, new RoleBasedDataScope()));
        when(preferenceService.get()).thenReturn(new PreferencesResponse("zh-CN", "Asia/Shanghai",
                new PreferencesResponse.NotificationChannels(true, false, false),
                new PreferencesResponse.QuietHours(false, "22:00", "08:00"), Map.of()));
        doReturn(NOW).when(service).currentTime();
        AuthContext.set(new UserPrincipal(USER, TENANT, "d-1", "张三", "zhangsan@example.com",
                Set.of("EMPLOYEE"), Set.of("schedule:read", "schedule:manage"), 1));
        when(confirmationPort.create(any())).thenReturn(
                new ConfirmationPort.CreatedConfirmation("9001", "PENDING", NOW.plusHours(24)));
        when(draftMapper.insertDraft(any())).thenReturn(1);
        when(draftMapper.updateWithVersion(any(), anyInt())).thenReturn(1);
        stubUsers();
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    // =====================================================================
    // 测试数据与断言辅助
    // =====================================================================

    private static void assertBiz(ThrowableAssert.ThrowingCallable call, String errorCode) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(errorCode));
    }

    private void stubUsers() {
        List<UserDirectoryPort.UserInfo> users = List.of(
                new UserDirectoryPort.UserInfo(ATTENDEE, TENANT, "陈默", "chenmo@example.com", "d-2", "ACTIVE"),
                new UserDirectoryPort.UserInfo(ATTENDEE2, TENANT, "李四", "lisi@example.com", "d-2", "ACTIVE"));
        when(userDirectoryPort.findByIds(eq(TENANT), anyCollection())).thenAnswer(invocation -> {
            Collection<String> ids = invocation.getArgument(1);
            List<UserDirectoryPort.UserInfo> result = new ArrayList<>();
            if (ids != null) {
                for (UserDirectoryPort.UserInfo user : users) {
                    if (ids.contains(user.userId())) {
                        result.add(user);
                    }
                }
            }
            return result;
        });
    }

    private static CreateScheduleDraftRequest structuredRequest() {
        CreateScheduleDraftRequest request = new CreateScheduleDraftRequest();
        request.setTitle("产品评审");
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0));
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 7, 0));
        request.setLocation("会议室 A");
        request.setAttendeeUserIds(new ArrayList<>(List.of(ATTENDEE)));
        request.setReminderMinutes(new ArrayList<>(List.of(15)));
        return request;
    }

    private ScheduleDraft draft() {
        ScheduleDraft draft = new ScheduleDraft();
        draft.setId(5001L);
        draft.setTenantId(TENANT_ID);
        draft.setUserId(USER_ID);
        draft.setSource("STRUCTURED");
        draft.setRawText("");
        draft.setTimeZone("Asia/Shanghai");
        draft.setTitle("产品评审");
        draft.setStartTime(DEC30_START);
        draft.setEndTime(DEC30_END);
        draft.setLocation("会议室 A");
        draft.setRoomId("");
        draft.setRoomName("");
        draft.setAttendees(DRAFT_ATTENDEES_JSON);
        draft.setReminderMinutes("[15]");
        draft.setConflicts("[]");
        draft.setAlternatives("[]");
        draft.setMissingFields("[]");
        draft.setStatus("READY");
        draft.setVersion(0);
        draft.setCreatedAt(NOW.minusHours(1));
        draft.setUpdatedAt(NOW.minusHours(1));
        return draft;
    }

    private Schedule schedule() {
        Schedule schedule = new Schedule();
        schedule.setId(7001L);
        schedule.setTenantId(TENANT_ID);
        schedule.setOrganizerId(USER_ID);
        schedule.setOrganizerName("张三");
        schedule.setTitle("产品评审");
        schedule.setStartTime(DEC30_START);
        schedule.setEndTime(DEC30_END);
        schedule.setLocation("会议室 A");
        schedule.setRoomId("");
        schedule.setRoomName("");
        schedule.setAttendees(SCHEDULE_ATTENDEES_JSON);
        schedule.setReminderMinutes("[15]");
        schedule.setSource("PLATFORM");
        schedule.setExternalEventId("evt_1");
        schedule.setSyncStatus("SYNCED");
        schedule.setStatus("ACTIVE");
        schedule.setSourceDraftId(5001L);
        schedule.setVersion(1);
        schedule.setCreatedAt(NOW.minusDays(1));
        schedule.setUpdatedAt(NOW.minusDays(1));
        return schedule;
    }

    private static Schedule overlap(long id, long organizerId, String organizerName,
                                    OffsetDateTime start, OffsetDateTime end, String attendeesJson) {
        Schedule s = new Schedule();
        s.setId(id);
        s.setTenantId(TENANT_ID);
        s.setOrganizerId(organizerId);
        s.setOrganizerName(organizerName);
        s.setTitle("其他日程");
        s.setStartTime(start);
        s.setEndTime(end);
        s.setAttendees(attendeesJson);
        s.setReminderMinutes("[]");
        s.setStatus("ACTIVE");
        return s;
    }

    // =====================================================================
    // 11.1 创建草稿
    // =====================================================================

    @Test
    void createDraft_withoutTextOrStructuredFieldsReturnsA0401() {
        assertBiz(() -> service.createDraft(new CreateScheduleDraftRequest()), "A0401");
        verifyNoInteractions(draftMapper);
    }

    @Test
    void createDraft_structuredReadyNoConflict() {
        CreateScheduleDraftRequest request = structuredRequest();
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getDraftId()).isNotBlank();
        assertThat(vo.getSource()).isEqualTo("STRUCTURED");
        assertThat(vo.getRawText()).isEmpty();
        assertThat(vo.getTimeZone()).isEqualTo("Asia/Shanghai");
        assertThat(vo.getTitle()).isEqualTo("产品评审");
        assertThat(vo.getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(vo.getEndTime()).isEqualTo("2026-12-30 07:00:00");
        assertThat(vo.getLocation()).isEqualTo("会议室 A");
        assertThat(vo.getReminderMinutes()).containsExactly(15);
        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getVersion()).isZero();
        assertThat(vo.getConflicts()).isEmpty();
        assertThat(vo.getAlternatives()).isEmpty();
        assertThat(vo.getMissingFields()).isEmpty();
        assertThat(vo.getAttendees()).hasSize(1);
        assertThat(vo.getAttendees().get(0).getUserId()).isEqualTo(ATTENDEE);
        assertThat(vo.getAttendees().get(0).getName()).isEqualTo("陈默");
        assertThat(vo.getAttendees().get(0).getEmail()).isEqualTo("chenmo@example.com");
        assertThat(vo.getAttendees().get(0).getMatchedFlag()).isTrue();
        assertThat(vo.getAttendees().get(0).getBusyFlag()).isFalse();
        assertThat(vo.getRoomId()).isEmpty();
        assertThat(vo.getRoomName()).isEmpty();
        assertThat(vo.getCreatedAt()).isEqualTo("2026-12-25 06:00:00");

        ArgumentCaptor<ScheduleDraft> captor = ArgumentCaptor.forClass(ScheduleDraft.class);
        verify(draftMapper).insertDraft(captor.capture());
        ScheduleDraft persisted = captor.getValue();
        assertThat(persisted.getId()).isNotNull();
        assertThat(persisted.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(persisted.getUserId()).isEqualTo(USER_ID);
        assertThat(persisted.getSource()).isEqualTo("STRUCTURED");
        assertThat(persisted.getRawText()).isEmpty();
        assertThat(persisted.getTimeZone()).isEqualTo("Asia/Shanghai");
        assertThat(persisted.getTitle()).isEqualTo("产品评审");
        assertThat(persisted.getStartTime()).isEqualTo(DEC30_START);
        assertThat(persisted.getEndTime()).isEqualTo(DEC30_END);
        assertThat(persisted.getLocation()).isEqualTo("会议室 A");
        assertThat(persisted.getRoomId()).isEmpty();
        assertThat(persisted.getAttendees()).contains("\"matchedFlag\":true");
        assertThat(persisted.getReminderMinutes()).isEqualTo("[15]");
        assertThat(persisted.getConflicts()).isEqualTo("[]");
        assertThat(persisted.getAlternatives()).isEqualTo("[]");
        assertThat(persisted.getMissingFields()).isEqualTo("[]");
        assertThat(persisted.getStatus()).isEqualTo("READY");
        assertThat(persisted.getVersion()).isZero();
        assertThat(persisted.getCreatedAt()).isEqualTo(NOW);
        assertThat(persisted.getUpdatedAt()).isEqualTo(NOW);

        ArgumentCaptor<AuditPort.AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditPort.AuditEvent.class);
        verify(auditPort).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().action()).isEqualTo("schedule.draft.create");
        assertThat(auditCaptor.getValue().resourceType()).isEqualTo("SCHEDULE");
        assertThat(auditCaptor.getValue().result()).isEqualTo("SUCCESS");

        verify(feishuCalendarPort).listFreeBusy(eq(List.of(ATTENDEE)), eq(DEC30_START), eq(DEC30_END));
        ArgumentCaptor<ScheduleOverlapQuery> overlapCaptor = ArgumentCaptor.forClass(ScheduleOverlapQuery.class);
        verify(scheduleMapper).selectOverlappingForUsers(overlapCaptor.capture());
        ScheduleOverlapQuery overlapQuery = overlapCaptor.getValue();
        assertThat(overlapQuery.tenantId()).isEqualTo(TENANT_ID);
        assertThat(overlapQuery.userIds()).containsExactly(ATTENDEE);
        assertThat(overlapQuery.excludeScheduleId()).isNull();
        assertThat(overlapQuery.startTime()).isEqualTo(DEC30_START);
        assertThat(overlapQuery.endTime()).isEqualTo(DEC30_END);
    }

    @Test
    void createDraft_unmatchedAttendeeKeepsMatchedFlagFalse() {
        CreateScheduleDraftRequest request = structuredRequest();
        request.setAttendeeUserIds(new ArrayList<>(List.of("999999", ATTENDEE, "999999")));
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getAttendees()).extracting(ScheduleDraftAttendeeVO::getUserId,
                        ScheduleDraftAttendeeVO::getName, ScheduleDraftAttendeeVO::getMatchedFlag)
                .containsExactly(tuple("999999", "", false), tuple(ATTENDEE, "陈默", true));
    }

    @Test
    void createDraft_structuredMissingEndTimeBecomesDraft() {
        CreateScheduleDraftRequest request = new CreateScheduleDraftRequest();
        request.setTitle("产品评审");
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0));
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getStatus()).isEqualTo("DRAFT");
        assertThat(vo.getMissingFields()).containsExactly("endTime");
        assertThat(vo.getConflicts()).isEmpty();
        assertThat(vo.getAlternatives()).isEmpty();
        // 缺字段不触发冲突检测（不调用忙闲端口与内部日程查询）
        verifyNoInteractions(feishuCalendarPort);
        verifyNoInteractions(scheduleMapper);
    }

    @Test
    void createDraft_missingTitleStartAndEndListsAllMissingFields() {
        CreateScheduleDraftRequest request = new CreateScheduleDraftRequest();
        request.setLocation("会议室 A");
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getStatus()).isEqualTo("DRAFT");
        assertThat(vo.getMissingFields()).containsExactly("title", "startTime", "endTime");
        assertThat(vo.getAttendees()).isEmpty();
    }

    @Test
    void createDraft_naturalLanguageMissingEndDefaultsTo60Minutes() {
        when(textParser.parse(eq("下周三下午两点和产品部评审，会议室 A，提前 15 分钟提醒"),
                any(), eq(NOW)))
                .thenReturn(new ScheduleTextParser.ParsedSchedule("产品部评审", DEC30_START, null,
                        "会议室 A", List.of(15), false));
        CreateScheduleDraftRequest request = new CreateScheduleDraftRequest();
        request.setText("下周三下午两点和产品部评审，会议室 A，提前 15 分钟提醒");

        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getSource()).isEqualTo("NATURAL_LANGUAGE");
        assertThat(vo.getRawText()).isEqualTo("下周三下午两点和产品部评审，会议室 A，提前 15 分钟提醒");
        assertThat(vo.getTitle()).isEqualTo("产品部评审");
        assertThat(vo.getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(vo.getEndTime()).isEqualTo("2026-12-30 07:00:00");
        assertThat(vo.getLocation()).isEqualTo("会议室 A");
        assertThat(vo.getReminderMinutes()).containsExactly(15);
        assertThat(vo.getMissingFields()).isEmpty();
        assertThat(vo.getStatus()).isEqualTo("READY");
    }

    @Test
    void createDraft_structuredFieldsOverrideParsedResult() {
        when(textParser.parse(anyString(), any(), any()))
                .thenReturn(new ScheduleTextParser.ParsedSchedule("模型标题", DEC30_START,
                        DEC30_START.plusMinutes(30), "线上", List.of(5), false));
        CreateScheduleDraftRequest request = new CreateScheduleDraftRequest();
        request.setText("随便描述一下");
        request.setTitle("结构化标题");
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0));
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 7, 0));
        request.setLocation("会议室 B");
        request.setReminderMinutes(new ArrayList<>(List.of(30)));

        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getSource()).isEqualTo("NATURAL_LANGUAGE");
        assertThat(vo.getTitle()).isEqualTo("结构化标题");
        assertThat(vo.getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(vo.getEndTime()).isEqualTo("2026-12-30 07:00:00");
        assertThat(vo.getLocation()).isEqualTo("会议室 B");
        assertThat(vo.getReminderMinutes()).containsExactly(30);
    }

    @Test
    void createDraft_naturalLanguageUnparseableBecomesDraft() {
        when(textParser.parse(anyString(), any(), any())).thenReturn(ScheduleTextParser.ParsedSchedule.empty());
        CreateScheduleDraftRequest request = new CreateScheduleDraftRequest();
        request.setText("随便写点");

        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getSource()).isEqualTo("NATURAL_LANGUAGE");
        assertThat(vo.getStatus()).isEqualTo("DRAFT");
        assertThat(vo.getMissingFields()).containsExactly("title", "startTime", "endTime");
        verifyNoInteractions(feishuCalendarPort);
    }

    @Test
    void createDraft_invalidTimeZoneReturnsA0402() {
        CreateScheduleDraftRequest request = structuredRequest();
        request.setTimeZone("Mars/Olympus");
        assertBiz(() -> service.createDraft(request), "A0402");
    }

    @Test
    void createDraft_endTimeNotAfterStartReturnsA0402() {
        CreateScheduleDraftRequest request = structuredRequest();
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 6, 0));
        assertBiz(() -> service.createDraft(request), "A0402");
    }

    @Test
    void createDraft_reminderMinutesOutOfRangeReturnsA0403() {
        CreateScheduleDraftRequest request = structuredRequest();
        request.setReminderMinutes(new ArrayList<>(List.of(2000)));
        assertBiz(() -> service.createDraft(request), "A0403");
    }

    @Test
    void createDraft_organizerOwnOverlapProducesTimeOverlapAndAlternatives() {
        Schedule busy = overlap(1L, ATTENDEE_ID, "陈默", DEC30_START, DEC30_END, "[]");
        when(scheduleMapper.selectOverlappingForUsers(any()))
                .thenReturn(List.of(busy));

        ScheduleDraftVO vo = service.createDraft(structuredRequest());

        assertThat(vo.getStatus()).isEqualTo("CONFLICT");
        assertThat(vo.getConflicts()).hasSize(1);
        ScheduleConflictVO conflict = vo.getConflicts().get(0);
        assertThat(conflict.getConflictType()).isEqualTo("TIME_OVERLAP");
        assertThat(conflict.getAttendeeName()).isEmpty();
        assertThat(conflict.getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(conflict.getEndTime()).isEqualTo("2026-12-30 07:00:00");
        assertThat(conflict.getDescription()).isNotBlank();
        assertThat(vo.getAttendees().get(0).getBusyFlag()).isTrue();
        assertThat(vo.getAlternatives()).hasSize(3);
        // 当前为 12-25 14:00 Asia/Shanghai，最早不早于当前且在工作时间内的候选：今天 14:00、14:30、15:00（步长 30 分钟）
        assertThat(vo.getAlternatives()).extracting(ScheduleAlternativeVO::getStartTime,
                        ScheduleAlternativeVO::getEndTime, ScheduleAlternativeVO::getAvailableCount,
                        ScheduleAlternativeVO::getTotalCount)
                .containsExactly(
                        tuple("2026-12-25 06:00:00", "2026-12-25 07:00:00", 1, 1),
                        tuple("2026-12-25 06:30:00", "2026-12-25 07:30:00", 1, 1),
                        tuple("2026-12-25 07:00:00", "2026-12-25 08:00:00", 1, 1));
    }

    @Test
    void createDraft_attendeeInternalOverlapProducesAttendeeBusy() {
        Schedule busy = overlap(2L, OTHER_USER_ID, "王五", DEC30_START, DEC30_END,
                "[{\"userId\":\"" + ATTENDEE + "\",\"name\":\"陈默\",\"status\":\"ACCEPTED\"}]");
        when(scheduleMapper.selectOverlappingForUsers(any()))
                .thenReturn(List.of(busy));

        ScheduleDraftVO vo = service.createDraft(structuredRequest());

        assertThat(vo.getStatus()).isEqualTo("CONFLICT");
        assertThat(vo.getConflicts()).hasSize(1);
        ScheduleConflictVO conflict = vo.getConflicts().get(0);
        assertThat(conflict.getConflictType()).isEqualTo("TIME_OVERLAP");
        assertThat(conflict.getAttendeeName()).isEmpty();
        assertThat(conflict.getDescription()).contains("陈默");
        assertThat(conflict.getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(conflict.getEndTime()).isEqualTo("2026-12-30 07:00:00");
        assertThat(vo.getAttendees().get(0).getBusyFlag()).isTrue();
        assertThat(vo.getAlternatives()).hasSizeLessThanOrEqualTo(3);
    }

    @Test
    void createDraft_feishuBusyMarksAttendeeBusy() {
        OffsetDateTime busyStart = DEC30_START.plusMinutes(15);
        OffsetDateTime busyEnd = DEC30_START.plusMinutes(45);
        when(feishuCalendarPort.listFreeBusy(anyList(), any(), any()))
                .thenReturn(Map.of(ATTENDEE, List.of(new FeishuCalendarPort.BusyRange(busyStart, busyEnd))));

        ScheduleDraftVO vo = service.createDraft(structuredRequest());

        assertThat(vo.getStatus()).isEqualTo("CONFLICT");
        assertThat(vo.getConflicts()).hasSize(1);
        ScheduleConflictVO conflict = vo.getConflicts().get(0);
        assertThat(conflict.getConflictType()).isEqualTo("TIME_OVERLAP");
        assertThat(conflict.getAttendeeName()).isEmpty();
        assertThat(conflict.getDescription()).contains("陈默");
        assertThat(conflict.getStartTime()).isEqualTo("2026-12-30 06:15:00");
        assertThat(conflict.getEndTime()).isEqualTo("2026-12-30 06:45:00");
        assertThat(vo.getAttendees().get(0).getBusyFlag()).isTrue();
    }

    @Test
    void createDraft_feishuFailureDegradesToInternalScheduleOnly() {
        when(feishuCalendarPort.listFreeBusy(anyList(), any(), any()))
                .thenThrow(new RuntimeException("feishu api unavailable"));

        ScheduleDraftVO vo = service.createDraft(structuredRequest());

        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getConflicts()).isEmpty();
    }

    @Test
    void createDraft_creatorNotAttendeeSameTimeDifferentPersonHasNoConflict() {
        // 创建者 USER 在同时段已有日程，但本次安排的是 ATTENDEE，创建者不占用
        Schedule creatorBusy = overlap(9L, USER_ID, "张三", DEC30_START, DEC30_END, "[]");
        when(scheduleMapper.selectOverlappingForUsers(any())).thenReturn(List.of(creatorBusy));

        ScheduleDraftVO vo = service.createDraft(structuredRequest());

        ArgumentCaptor<ScheduleOverlapQuery> overlapCaptor = ArgumentCaptor.forClass(ScheduleOverlapQuery.class);
        verify(scheduleMapper).selectOverlappingForUsers(overlapCaptor.capture());
        assertThat(overlapCaptor.getValue().userIds()).containsExactly(ATTENDEE);
        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getConflicts()).isEmpty();
    }

    @Test
    void createDraft_sameRoomSameTimeProducesRoomBusyWithRoomAndScheduleTitle() {
        MeetingRoom room = new MeetingRoom();
        room.setId(101L);
        room.setTenantId(TENANT_ID);
        room.setName("会议室A");
        room.setStatus("ACTIVE");
        when(meetingRoomMapper.selectActiveById(TENANT_ID, 101L)).thenReturn(room);
        Schedule roomBusy = overlap(10L, USER_ID, "张三", DEC30_START, DEC30_END, "[]");
        roomBusy.setTitle("答辩");
        roomBusy.setRoomId("101");
        roomBusy.setRoomName("会议室A");
        when(scheduleMapper.selectOverlappingForRoom(eq(TENANT_ID), eq("101"),
                eq(DEC30_START), eq(DEC30_END), isNull())).thenReturn(List.of(roomBusy));

        CreateScheduleDraftRequest request = structuredRequest();
        request.setRoomId("101");
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getStatus()).isEqualTo("CONFLICT");
        assertThat(vo.getConflicts()).hasSize(1);
        ScheduleConflictVO conflict = vo.getConflicts().get(0);
        assertThat(conflict.getConflictType()).isEqualTo("ROOM_BUSY");
        assertThat(conflict.getAttendeeName()).isEqualTo("会议室A");
        assertThat(conflict.getDescription()).contains("会议室A").contains("答辩");
    }

    @Test
    void createDraft_personConflictDescriptionNamesPersonAndSchedule() {
        Schedule busy = overlap(11L, ATTENDEE_ID, "陈默", DEC30_START, DEC30_END, "[]");
        busy.setTitle("产品评审会");
        when(scheduleMapper.selectOverlappingForUsers(any())).thenReturn(List.of(busy));

        ScheduleDraftVO vo = service.createDraft(structuredRequest());

        assertThat(vo.getConflicts()).hasSize(1);
        ScheduleConflictVO conflict = vo.getConflicts().get(0);
        assertThat(conflict.getConflictType()).isEqualTo("TIME_OVERLAP");
        assertThat(conflict.getDescription()).contains("陈默").contains("产品评审会");
    }

    @Test
    void createDraft_noAttendeesCreatorConflictShowsCreatorName() {
        Schedule busy = overlap(12L, USER_ID, "张三", DEC30_START, DEC30_END, "[]");
        busy.setTitle("例会");
        when(scheduleMapper.selectOverlappingForUsers(any())).thenReturn(List.of(busy));

        CreateScheduleDraftRequest request = structuredRequest();
        request.setAttendeeUserIds(new ArrayList<>());
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getConflicts()).hasSize(1);
        ScheduleConflictVO conflict = vo.getConflicts().get(0);
        assertThat(conflict.getConflictType()).isEqualTo("TIME_OVERLAP");
        assertThat(conflict.getDescription()).contains("张三").contains("例会").doesNotContain(USER);
    }

    @Test
    void createDraft_organizerOwnScheduleWithOtherAttendeesDoesNotBlockCreator() {
        // 创建者代他人建的日程（organizer=USER，attendees=ATTENDEE）不应占用创建者时段
        Schedule delegated = overlap(13L, USER_ID, "张三", DEC30_START, DEC30_END,
                "[{\"userId\":\"" + ATTENDEE + "\",\"name\":\"陈默\",\"status\":\"INVITED\"}]");
        when(scheduleMapper.selectOverlappingForUsers(any())).thenReturn(List.of(delegated));

        CreateScheduleDraftRequest request = structuredRequest();
        request.setAttendeeUserIds(new ArrayList<>());
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getConflicts()).isEmpty();
    }

    @Test
    void createDraft_onlineMeetingSkipsRoomBusy() {
        MeetingRoom room = new MeetingRoom();
        room.setId(102L);
        room.setTenantId(TENANT_ID);
        room.setName("线上会议");
        room.setStatus("ACTIVE");
        when(meetingRoomMapper.selectActiveById(TENANT_ID, 102L)).thenReturn(room);

        CreateScheduleDraftRequest request = structuredRequest();
        request.setRoomId("102");
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getConflicts()).isEmpty();
        verify(scheduleMapper, never()).selectOverlappingForRoom(anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void createDraft_busyRangesAreClampedAndMergedPerUser() {
        when(feishuCalendarPort.listFreeBusy(anyList(), any(), any()))
                .thenReturn(Map.of(ATTENDEE, List.of(
                        new FeishuCalendarPort.BusyRange(DEC30_START.minusHours(1), DEC30_START.plusMinutes(30)))));
        Schedule internal = overlap(3L, ATTENDEE_ID, "陈默", DEC30_START.plusMinutes(15), DEC30_END.plusHours(1), "[]");
        when(scheduleMapper.selectOverlappingForUsers(any()))
                .thenReturn(List.of(internal));

        ScheduleDraftVO vo = service.createDraft(structuredRequest());

        assertThat(vo.getConflicts()).hasSize(1);
        assertThat(vo.getConflicts().get(0).getConflictType()).isEqualTo("TIME_OVERLAP");
        assertThat(vo.getConflicts().get(0).getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(vo.getConflicts().get(0).getEndTime()).isEqualTo("2026-12-30 07:00:00");
    }

    @Test
    void createDraft_alternativesPreferFullyAvailableSlotsWithinWorkingHours() {
        // 原始时段冲突：组织者内部日程占用原时段
        Schedule busy = overlap(1L, ATTENDEE_ID, "陈默", DEC30_START, DEC30_END, "[]");
        when(scheduleMapper.selectOverlappingForUsers(any()))
                .thenReturn(List.of(busy));
        // 参会人 1 从今天 00:00（Asia/Shanghai）忙到明天 12:00（Asia/Shanghai）= 2026-12-25 16:00Z ~ 2026-12-26 04:00Z
        OffsetDateTime busyStart = OffsetDateTime.of(2026, 12, 25, 0, 0, 0, 0, ZoneOffset.ofHours(8))
                .withOffsetSameInstant(ZoneOffset.UTC);
        OffsetDateTime busyEnd = OffsetDateTime.of(2026, 12, 26, 12, 0, 0, 0, ZoneOffset.ofHours(8))
                .withOffsetSameInstant(ZoneOffset.UTC);
        when(feishuCalendarPort.listFreeBusy(anyList(), any(), any()))
                .thenReturn(Map.of(ATTENDEE, List.of(new FeishuCalendarPort.BusyRange(busyStart, busyEnd))));

        CreateScheduleDraftRequest request = structuredRequest();
        request.setAttendeeUserIds(new ArrayList<>(List.of(ATTENDEE, ATTENDEE2)));
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getStatus()).isEqualTo("CONFLICT");
        assertThat(vo.getAlternatives()).hasSize(3);
        // 全空闲（2/2）时段优先于部分空闲（1/2）：明天 12:00 起，每 30 分钟一个候选
        assertThat(vo.getAlternatives()).extracting(ScheduleAlternativeVO::getStartTime,
                        ScheduleAlternativeVO::getEndTime, ScheduleAlternativeVO::getAvailableCount,
                        ScheduleAlternativeVO::getTotalCount)
                .containsExactly(
                        tuple("2026-12-26 04:00:00", "2026-12-26 05:00:00", 2, 2),
                        tuple("2026-12-26 04:30:00", "2026-12-26 05:30:00", 2, 2),
                        tuple("2026-12-26 05:00:00", "2026-12-26 06:00:00", 2, 2));
        for (ScheduleAlternativeVO alternative : vo.getAlternatives()) {
            LocalDateTime local = LocalDateTime.parse(alternative.getStartTime(),
                    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")).plusHours(8);
            assertThat(local.getHour()).isBetween(9, 17);
        }
    }

    @Test
    void createDraft_withoutRoomIdKeepsRoomFieldsEmptyAndSkipsRoomBusy() {
        CreateScheduleDraftRequest request = structuredRequest();

        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getRoomId()).isEmpty();
        assertThat(vo.getRoomName()).isEmpty();
        assertThat(vo.getConflicts()).isEmpty();
    }

    // =====================================================================
    // 11.2 修改草稿
    // =====================================================================

    @Test
    void updateDraft_notFoundReturnsA0420() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(null);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        assertBiz(() -> service.updateDraft("5001", request), "A0420");
    }

    @Test
    void updateDraft_otherUsersDraftReturnsA0302() {
        ScheduleDraft draft = draft();
        draft.setUserId(OTHER_USER_ID);
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        assertBiz(() -> service.updateDraft("5001", request), "A0302");
    }

    @Test
    void updateDraft_expiredDraftReturnsA0420() {
        ScheduleDraft draft = draft();
        draft.setCreatedAt(NOW.minusDays(8));
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        assertBiz(() -> service.updateDraft("5001", request), "A0420");
    }

    @Test
    void updateDraft_draftAtSevenDayBoundaryIsStillEditable() {
        ScheduleDraft draft = draft();
        draft.setCreatedAt(NOW.minusDays(7));
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);

        ScheduleDraftVO vo = service.updateDraft("5001", request);

        assertThat(vo.getVersion()).isEqualTo(1);
    }

    @Test
    void updateDraft_versionMismatchReturnsA0430() {
        ScheduleDraft draft = draft();
        draft.setVersion(2);
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(1);
        assertBiz(() -> service.updateDraft("5001", request), "A0430");
        verify(draftMapper, never()).updateWithVersion(any(), anyInt());
    }

    @Test
    void updateDraft_successUpdatesFieldsAndRerunsDetection() {
        ScheduleDraft draft = draft();
        draft.setConflicts("[{\"conflictType\":\"ATTENDEE_BUSY\",\"attendeeName\":\"陈默\",\"startTime\":\"2026-12-30 06:00:00\",\"endTime\":\"2026-12-30 07:00:00\",\"description\":\"旧冲突\"}]");
        draft.setAlternatives("[{\"startTime\":\"2026-12-31 01:00:00\",\"endTime\":\"2026-12-31 02:00:00\",\"availableCount\":1,\"totalCount\":1}]");
        draft.setStatus("CONFLICT");
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setTitle("新标题");
        request.setLocation(null);
        request.setReminderMinutes(new ArrayList<>(List.of(5, 15, 5)));

        ScheduleDraftVO vo = service.updateDraft("5001", request);

        assertThat(vo.getDraftId()).isEqualTo("5001");
        assertThat(vo.getVersion()).isEqualTo(1);
        assertThat(vo.getTitle()).isEqualTo("新标题");
        assertThat(vo.getLocation()).isEmpty();
        assertThat(vo.getReminderMinutes()).containsExactly(5, 15);
        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getConflicts()).isEmpty();
        assertThat(vo.getAlternatives()).isEmpty();
        assertThat(vo.getUpdatedAt()).isEqualTo("2026-12-25 06:00:00");

        ArgumentCaptor<ScheduleDraft> captor = ArgumentCaptor.forClass(ScheduleDraft.class);
        verify(draftMapper).updateWithVersion(captor.capture(), eq(0));
        ScheduleDraft updated = captor.getValue();
        assertThat(updated.getTitle()).isEqualTo("新标题");
        assertThat(updated.getLocation()).isEmpty();
        assertThat(updated.getRoomId()).isEmpty();
        assertThat(updated.getReminderMinutes()).isEqualTo("[5,15]");
        assertThat(updated.getStatus()).isEqualTo("READY");
        assertThat(updated.getConflicts()).isEqualTo("[]");
        assertThat(updated.getAlternatives()).isEqualTo("[]");
        assertThat(updated.getMissingFields()).isEqualTo("[]");
        assertThat(updated.getVersion()).isEqualTo(1);
        verify(feishuCalendarPort, times(1)).listFreeBusy(anyList(), any(), any());
    }

    @Test
    void updateDraft_optimisticLockRaceReturnsA0430() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft());
        when(draftMapper.updateWithVersion(any(), eq(0))).thenReturn(0);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setTitle("新标题");
        assertBiz(() -> service.updateDraft("5001", request), "A0430");
    }

    @Test
    void updateDraft_explicitNullTitleBecomesDraft() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft());
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setTitle(null);

        ScheduleDraftVO vo = service.updateDraft("5001", request);

        assertThat(vo.getTitle()).isEmpty();
        assertThat(vo.getStatus()).isEqualTo("DRAFT");
        assertThat(vo.getMissingFields()).containsExactly("title");
        assertThat(vo.getConflicts()).isEmpty();
        assertThat(vo.getAlternatives()).isEmpty();
        verifyNoInteractions(feishuCalendarPort);
    }

    @Test
    void updateDraft_changingTimeToConflictingSlotMarksConflictAndAlternatives() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft());
        OffsetDateTime newStart = DEC30_START.plusHours(2);
        OffsetDateTime newEnd = DEC30_END.plusHours(2);
        Schedule busy = overlap(4L, OTHER_USER_ID, "王五", newStart, newEnd,
                "[{\"userId\":\"" + ATTENDEE + "\",\"name\":\"陈默\",\"status\":\"ACCEPTED\"}]");
        when(scheduleMapper.selectOverlappingForUsers(any()))
                .thenReturn(List.of(busy));
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 8, 0));
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 9, 0));

        ScheduleDraftVO vo = service.updateDraft("5001", request);

        assertThat(vo.getStatus()).isEqualTo("CONFLICT");
        assertThat(vo.getConflicts()).hasSize(1);
        assertThat(vo.getConflicts().get(0).getConflictType()).isEqualTo("TIME_OVERLAP");
        assertThat(vo.getAttendees().get(0).getBusyFlag()).isTrue();
        assertThat(vo.getAlternatives()).hasSize(3);
        verify(draftMapper).updateWithVersion(any(), eq(0));
    }

    @Test
    void updateDraft_startAfterEndReturnsA0402() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft());
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 8, 0));
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 7, 0));
        assertBiz(() -> service.updateDraft("5001", request), "A0402");
        verify(draftMapper, never()).updateWithVersion(any(), anyInt());
    }

    @Test
    void updateDraft_attendeeChangeRebuildsMatchedAttendees() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft());
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setAttendeeUserIds(new ArrayList<>(List.of(ATTENDEE2)));

        ScheduleDraftVO vo = service.updateDraft("5001", request);

        assertThat(vo.getAttendees()).extracting(ScheduleDraftAttendeeVO::getUserId,
                        ScheduleDraftAttendeeVO::getName, ScheduleDraftAttendeeVO::getMatchedFlag)
                .containsExactly(tuple(ATTENDEE2, "李四", true));
    }

    // =====================================================================
    // 11.3 提交创建
    // =====================================================================

    @Test
    void submitCreate_readyDraftCreatesCalendarCreateConfirmation() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft());
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("5001");

        ConfirmationRefVO vo = service.submitCreate(request);

        assertThat(vo.getConfirmationId()).isEqualTo("9001");
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getExpiresAt()).isEqualTo("2026-12-26 06:00:00");

        ArgumentCaptor<ConfirmationPort.CreateConfirmationCommand> captor =
                ArgumentCaptor.forClass(ConfirmationPort.CreateConfirmationCommand.class);
        verify(confirmationPort).create(captor.capture());
        ConfirmationPort.CreateConfirmationCommand command = captor.getValue();
        assertThat(command.tenantId()).isEqualTo(TENANT);
        assertThat(command.requestedBy()).isEqualTo(USER);
        assertThat(command.confirmationType()).isEqualTo(ConfirmationConfirmationType.CALENDAR_CREATE);
        assertThat(command.title()).startsWith("创建日程：产品评审");
        assertThat(command.summary()).contains("产品评审").contains("1 位参会人");
        assertThat(command.riskLevel()).isEqualTo(ConfirmationRiskLevel.MEDIUM);
        assertThat(command.editableFields()).containsExactlyInAnyOrder(
                "title", "startTime", "endTime", "location", "reminderMinutes", "priority", "description");
        assertThat(command.editableFields()).doesNotContain("attendeeUserIds");
        assertThat(command.expiresAt()).isEqualTo(NOW.plusHours(24));
        assertThat(command.taskId()).isNull();
        assertThat(command.stepId()).isNull();

        Map<String, Object> payload = command.payload();
        assertThat(payload).containsEntry("draftId", "5001")
                .containsEntry("title", "产品评审")
                .containsEntry("startTime", "2026-12-30 06:00:00")
                .containsEntry("endTime", "2026-12-30 07:00:00")
                .containsEntry("location", "会议室 A")
                .containsEntry("roomId", "");
        assertThat((List<String>) payload.get("attendeeUserIds")).containsExactly(ATTENDEE);
        assertThat((List<Integer>) payload.get("reminderMinutes")).containsExactly(15);

        // 不直接写日历、不创建 schedule 行
        verifyNoInteractions(scheduleMapper);
        verifyNoInteractions(feishuCalendarPort);
        verify(draftMapper, never()).updateWithVersion(any(), anyInt());
        verify(auditPort).record(any());
    }

    @Test
    void submitCreate_reusesExistingActiveConfirmationInsteadOfCreatingDuplicate() {
        ScheduleDraft draft = draft();
        OffsetDateTime expiresAt = NOW.plusHours(6);
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        when(confirmationPort.findActive(TENANT, ConfirmationConfirmationType.CALENDAR_CREATE, USER,
                "draftId", "5001")).thenReturn(Optional.of(
                new ConfirmationPort.ExistingConfirmation("395107526963761152", "PENDING", expiresAt)));
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("5001");

        ConfirmationRefVO vo = service.submitCreate(request);

        assertThat(vo.getConfirmationId()).isEqualTo("395107526963761152");
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getExpiresAt()).isEqualTo("2026-12-25 12:00:00");
        verify(draftMapper).lockActive(TENANT_ID, 5001L);
        verify(confirmationPort).findActive(TENANT, ConfirmationConfirmationType.CALENDAR_CREATE, USER,
                "draftId", "5001");
        verify(confirmationPort, never()).create(any());
        verifyNoInteractions(scheduleMapper, feishuCalendarPort);
        ArgumentCaptor<AuditPort.AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditPort.AuditEvent.class);
        verify(auditPort).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().action()).isEqualTo("schedule.create.submit");
        assertThat(auditCaptor.getValue().detail())
                .contains("confirmationId=395107526963761152").contains("reused=true");
    }

    @Test
    void submitCreate_conflictDraftReturnsA0430WithUserTip() {
        ScheduleDraft draft = draft();
        draft.setStatus("CONFLICT");
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("5001");

        assertThatThrownBy(() -> service.submitCreate(request))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("A0430");
                    assertThat(e.getUserTip()).isEqualTo("请先解决时间冲突或补齐必填信息");
                });
        verifyNoInteractions(confirmationPort);
    }

    @Test
    void submitCreate_draftStatusReturnsA0430() {
        ScheduleDraft draft = draft();
        draft.setStatus("DRAFT");
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("5001");
        assertBiz(() -> service.submitCreate(request), "A0430");
        verifyNoInteractions(confirmationPort);
    }

    @Test
    void submitCreate_notFoundReturnsA0420() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(null);
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("5001");
        assertBiz(() -> service.submitCreate(request), "A0420");
    }

    @Test
    void submitCreate_otherUsersDraftReturnsA0302() {
        ScheduleDraft draft = draft();
        draft.setUserId(OTHER_USER_ID);
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("5001");
        assertBiz(() -> service.submitCreate(request), "A0302");
    }

    @Test
    void submitCreate_expiredDraftReturnsA0420() {
        ScheduleDraft draft = draft();
        draft.setCreatedAt(NOW.minusDays(8));
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("5001");
        assertBiz(() -> service.submitCreate(request), "A0420");
    }

    @Test
    void submitCreate_blankDraftIdReturnsA0401() {
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId(" ");
        assertBiz(() -> service.submitCreate(request), "A0401");
    }

    @Test
    void submitCreate_nonNumericDraftIdReturnsA0402() {
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("abc");
        assertBiz(() -> service.submitCreate(request), "A0402");
    }

    @Test
    void submitCreate_emptyConfirmationIdReturnsInternalError() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft());
        when(confirmationPort.create(any()))
                .thenReturn(new ConfirmationPort.CreatedConfirmation("", "PENDING", NOW.plusHours(24)));
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("5001");
        assertBiz(() -> service.submitCreate(request), "B0001");
    }

    // =====================================================================
    // 11.4 日程列表
    // =====================================================================

    private static ScheduleListQuery listQuery(LocalDateTime from, LocalDateTime to) {
        ScheduleListQuery query = new ScheduleListQuery();
        query.setStartTime(from);
        query.setEndTime(to);
        return query;
    }

    @Test
    void list_missingRangeReturnsA0401() {
        ScheduleListQuery query = new ScheduleListQuery();
        assertBiz(() -> service.list(query), "A0401");
    }

    @Test
    void list_endBeforeStartReturnsA0402() {
        ScheduleListQuery query = listQuery(LocalDateTime.of(2026, 12, 31, 0, 0),
                LocalDateTime.of(2026, 12, 1, 0, 0));
        assertBiz(() -> service.list(query), "A0402");
    }

    @Test
    void list_spanOver62DaysReturnsA0403() {
        ScheduleListQuery query = listQuery(LocalDateTime.of(2026, 10, 1, 0, 0),
                LocalDateTime.of(2026, 12, 3, 0, 0));
        assertBiz(() -> service.list(query), "A0403");
    }

    @Test
    void list_spanExactly62DaysIsAllowed() {
        ScheduleListQuery query = listQuery(LocalDateTime.of(2026, 10, 1, 0, 0),
                LocalDateTime.of(2026, 12, 2, 0, 0));
        when(scheduleMapper.countVisible(any())).thenReturn(0L);

        PageResult<ScheduleVO> result = service.list(query);

        assertThat(result.getTotal()).isZero();
        assertThat(result.getList()).isEmpty();
    }

    @Test
    void list_unsupportedSortByReturnsA0402() {
        ScheduleListQuery query = listQuery(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0));
        query.setSortBy("createdAt");
        assertBiz(() -> service.list(query), "A0402");
    }

    @Test
    void list_pageSizeOver100ReturnsA0403() {
        ScheduleListQuery query = listQuery(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0));
        query.setPageSize(101);
        assertBiz(() -> service.list(query), "A0403");
    }

    @Test
    void list_emptyTotalReturnsEmptyPageWithoutPageQuery() {
        ScheduleListQuery query = listQuery(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0));
        when(scheduleMapper.countVisible(any())).thenReturn(0L);

        PageResult<ScheduleVO> result = service.list(query);

        assertThat(result.getTotal()).isZero();
        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(20);
        assertThat(result.getList()).isEmpty();
        verify(scheduleMapper, never()).selectVisiblePage(any());
    }

    @Test
    void list_mapsRowsAndClampsPageWithDefaultDescSort() {
        ScheduleListQuery query = listQuery(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0));
        query.setPageNum(5);
        query.setPageSize(2);
        when(scheduleMapper.countVisible(any())).thenReturn(5L);
        when(scheduleMapper.selectVisiblePage(any())).thenReturn(List.of(schedule()));

        PageResult<ScheduleVO> result = service.list(query);

        // total=5, pageSize=2 → 3 页；请求第 5 页收敛到第 3 页，offset = (3-1)*2 = 4
        assertThat(result.getPageNum()).isEqualTo(3);
        assertThat(result.getPageSize()).isEqualTo(2);
        assertThat(result.getTotal()).isEqualTo(5);
        assertThat(result.getPages()).isEqualTo(3);
        assertThat(result.getList()).hasSize(1);
        ScheduleVO vo = result.getList().get(0);
        assertThat(vo.getScheduleId()).isEqualTo("7001");
        assertThat(vo.getTitle()).isEqualTo("产品评审");
        assertThat(vo.getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(vo.getEndTime()).isEqualTo("2026-12-30 07:00:00");
        assertThat(vo.getLocation()).isEqualTo("会议室 A");
        assertThat(vo.getOrganizerId()).isEqualTo(USER);
        assertThat(vo.getOrganizerName()).isEqualTo("张三");
        assertThat(vo.getAttendees()).extracting(ScheduleAttendeeVO::getUserId,
                        ScheduleAttendeeVO::getName, ScheduleAttendeeVO::getStatus)
                .containsExactly(tuple(ATTENDEE, "陈默", "ACCEPTED"));
        assertThat(vo.getRoomId()).isEmpty();
        assertThat(vo.getRoomName()).isEmpty();
        assertThat(vo.getSource()).isEqualTo("PLATFORM");
        assertThat(vo.getExternalEventId()).isEqualTo("evt_1");
        assertThat(vo.getSyncStatus()).isEqualTo("SYNCED");
        assertThat(vo.getStatus()).isEqualTo("ACTIVE");
        assertThat(vo.getReminderMinutes()).containsExactly(15);
        assertThat(vo.getVersion()).isEqualTo(1);
        assertThat(vo.getCreatedAt()).isEqualTo("2026-12-24 06:00:00");
        assertThat(vo.getUpdatedAt()).isEqualTo("2026-12-24 06:00:00");

        ArgumentCaptor<ScheduleListCondition> pageCaptor = ArgumentCaptor.forClass(ScheduleListCondition.class);
        verify(scheduleMapper).selectVisiblePage(pageCaptor.capture());
        ScheduleListCondition pageCondition = pageCaptor.getValue();
        assertThat(pageCondition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(pageCondition.userId()).isEqualTo(USER_ID);
        assertThat(pageCondition.userIdText()).isEqualTo(USER);
        assertThat(pageCondition.rangeStart()).isEqualTo(OffsetDateTime.of(2026, 12, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        assertThat(pageCondition.rangeEnd()).isEqualTo(OffsetDateTime.of(2026, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC));
        assertThat(pageCondition.asc()).isFalse();
        assertThat(pageCondition.limit()).isEqualTo(2);
        assertThat(pageCondition.offset()).isEqualTo(4L);
    }

    @Test
    void list_ascSortOrderPassesAscTrue() {
        ScheduleListQuery query = listQuery(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0));
        query.setSortBy("startTime");
        query.setSortOrder("ASC");
        when(scheduleMapper.countVisible(any())).thenReturn(1L);
        when(scheduleMapper.selectVisiblePage(any())).thenReturn(List.of(schedule()));

        PageResult<ScheduleVO> result = service.list(query);

        assertThat(result.getList()).hasSize(1);
        ArgumentCaptor<ScheduleListCondition> pageCaptor = ArgumentCaptor.forClass(ScheduleListCondition.class);
        verify(scheduleMapper).selectVisiblePage(pageCaptor.capture());
        ScheduleListCondition pageCondition = pageCaptor.getValue();
        assertThat(pageCondition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(pageCondition.userId()).isEqualTo(USER_ID);
        assertThat(pageCondition.userIdText()).isEqualTo(USER);
        assertThat(pageCondition.asc()).isTrue();
        assertThat(pageCondition.limit()).isEqualTo(20);
        assertThat(pageCondition.offset()).isEqualTo(0L);
    }

    // =====================================================================
    // 11.5 日程详情
    // =====================================================================

    @Test
    void detail_organizerCanView() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());

        ScheduleVO vo = service.detail("7001");

        assertThat(vo.getScheduleId()).isEqualTo("7001");
        assertThat(vo.getOrganizerId()).isEqualTo(USER);
        assertThat(vo.getAttendees()).hasSize(1);
    }

    @Test
    void detail_attendeeCanView() {
        Schedule schedule = schedule();
        schedule.setOrganizerId(OTHER_USER_ID);
        schedule.setOrganizerName("王五");
        schedule.setAttendees("[{\"userId\":\"" + USER + "\",\"name\":\"张三\",\"status\":\"ACCEPTED\"}]");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);

        ScheduleVO vo = service.detail("7001");

        assertThat(vo.getScheduleId()).isEqualTo("7001");
        assertThat(vo.getOrganizerName()).isEqualTo("王五");
    }

    @Test
    void detail_cancelledScheduleStillReturnedWithCancelledStatus() {
        Schedule schedule = schedule();
        schedule.setStatus("CANCELLED");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);

        ScheduleVO vo = service.detail("7001");

        assertThat(vo.getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void detail_notFoundReturnsA0420() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.detail("7001"), "A0420");
    }

    @Test
    void detail_otherUserReturnsA0302() {
        Schedule schedule = schedule();
        schedule.setOrganizerId(OTHER_USER_ID);
        schedule.setAttendees("[]");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);
        assertBiz(() -> service.detail("7001"), "A0302");
    }

    @Test
    void detail_nonNumericIdReturnsA0402() {
        assertBiz(() -> service.detail("abc"), "A0402");
    }

    // =====================================================================
    // 11.6 修改日程
    // =====================================================================

    @Test
    void update_missingVersionReturnsA0401() {
        assertBiz(() -> service.update("7001", new UpdateScheduleRequest()), "A0401");
    }

    @Test
    void update_notFoundReturnsA0420() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(null);
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        assertBiz(() -> service.update("7001", request), "A0420");
    }

    @Test
    void update_nonOrganizerReturnsA0302() {
        Schedule schedule = schedule();
        schedule.setOrganizerId(OTHER_USER_ID);
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        assertBiz(() -> service.update("7001", request), "A0302");
    }

    @Test
    void update_cancelledScheduleReturnsA0430() {
        Schedule schedule = schedule();
        schedule.setStatus("CANCELLED");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        assertBiz(() -> service.update("7001", request), "A0430");
    }

    @Test
    void update_versionMismatchReturnsA0430() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(2);
        assertBiz(() -> service.update("7001", request), "A0430");
        verifyNoInteractions(confirmationPort);
    }

    @Test
    void update_explicitNullStartTimeReturnsA0402() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        request.setStartTime(null);
        assertBiz(() -> service.update("7001", request), "A0402");
    }

    @Test
    void update_endNotAfterStartReturnsA0402() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 8, 0));
        assertBiz(() -> service.update("7001", request), "A0402");
    }

    @Test
    void update_reminderMinutesOutOfRangeReturnsA0403() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        request.setReminderMinutes(new ArrayList<>(List.of(-1)));
        assertBiz(() -> service.update("7001", request), "A0403");
    }

    @Test
    void update_successCreatesCalendarUpdateConfirmationWithoutMutatingSchedule() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        request.setTitle("改期评审");
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 7, 0));
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 8, 0));
        request.setLocation(null);

        ConfirmationRefVO vo = service.update("7001", request);

        assertThat(vo.getConfirmationId()).isEqualTo("9001");
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getExpiresAt()).isEqualTo("2026-12-26 06:00:00");

        ArgumentCaptor<ConfirmationPort.CreateConfirmationCommand> captor =
                ArgumentCaptor.forClass(ConfirmationPort.CreateConfirmationCommand.class);
        verify(confirmationPort).create(captor.capture());
        ConfirmationPort.CreateConfirmationCommand command = captor.getValue();
        assertThat(command.confirmationType()).isEqualTo(ConfirmationConfirmationType.CALENDAR_UPDATE);
        assertThat(command.title()).isEqualTo("修改日程：改期评审");
        assertThat(command.summary()).contains("改期评审").doesNotContain("冲突");
        assertThat(command.riskLevel()).isEqualTo(ConfirmationRiskLevel.MEDIUM);
        assertThat(command.editableFields()).containsExactlyInAnyOrder(
                "title", "startTime", "endTime", "location", "reminderMinutes", "priority", "description");
        assertThat(command.editableFields()).doesNotContain("attendeeUserIds");

        Map<String, Object> payload = command.payload();
        assertThat(payload).containsEntry("scheduleId", "7001")
                .containsEntry("version", 1)
                .containsEntry("title", "改期评审")
                .containsEntry("startTime", "2026-12-30 07:00:00")
                .containsEntry("endTime", "2026-12-30 08:00:00")
                .containsEntry("location", "")
                .containsEntry("externalEventId", "evt_1");
        assertThat((List<String>) payload.get("attendeeUserIds")).containsExactly(ATTENDEE);
        assertThat((List<?>) payload.get("conflicts")).isEmpty();

        // 不直接修改 schedule 行；冲突检测排除自身
        verify(scheduleMapper, never()).insert(any(Schedule.class));
        verify(scheduleMapper, never()).updateById(any(Schedule.class));
        ArgumentCaptor<ScheduleOverlapQuery> overlapCaptor = ArgumentCaptor.forClass(ScheduleOverlapQuery.class);
        verify(scheduleMapper).selectOverlappingForUsers(overlapCaptor.capture());
        ScheduleOverlapQuery overlapQuery = overlapCaptor.getValue();
        assertThat(overlapQuery.tenantId()).isEqualTo(TENANT_ID);
        assertThat(overlapQuery.userIds()).containsExactly(ATTENDEE);
        assertThat(overlapQuery.excludeScheduleId()).isEqualTo(7001L);
        assertThat(overlapQuery.startTime())
                .isEqualTo(OffsetDateTime.of(2026, 12, 30, 7, 0, 0, 0, ZoneOffset.UTC));
        assertThat(overlapQuery.endTime())
                .isEqualTo(OffsetDateTime.of(2026, 12, 30, 8, 0, 0, 0, ZoneOffset.UTC));
        verify(auditPort).record(any());
    }

    @Test
    void update_conflictsStillCreateConfirmationWithConflictsHint() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        OffsetDateTime newStart = OffsetDateTime.of(2026, 12, 30, 7, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime newEnd = OffsetDateTime.of(2026, 12, 30, 8, 0, 0, 0, ZoneOffset.UTC);
        Schedule busy = overlap(2L, OTHER_USER_ID, "王五", newStart, newEnd,
                "[{\"userId\":\"" + ATTENDEE + "\",\"name\":\"陈默\",\"status\":\"ACCEPTED\"}]");
        when(scheduleMapper.selectOverlappingForUsers(any()))
                .thenReturn(List.of(busy));
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 7, 0));
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 8, 0));

        ConfirmationRefVO vo = service.update("7001", request);

        assertThat(vo.getConflicts()).hasSize(1);
        assertThat(vo.getConflicts().get(0)).contains("陈默");
        ArgumentCaptor<ConfirmationPort.CreateConfirmationCommand> captor =
                ArgumentCaptor.forClass(ConfirmationPort.CreateConfirmationCommand.class);
        verify(confirmationPort).create(captor.capture());
        ConfirmationPort.CreateConfirmationCommand command = captor.getValue();
        assertThat(command.confirmationType()).isEqualTo(ConfirmationConfirmationType.CALENDAR_UPDATE);
        assertThat(command.summary()).contains("重新检测到 1 项冲突");
        @SuppressWarnings("unchecked")
        List<ScheduleConflictVO> conflicts = (List<ScheduleConflictVO>) command.payload().get("conflicts");
        assertThat(conflicts).hasSize(1);
        assertThat(conflicts.get(0).getConflictType()).isEqualTo("TIME_OVERLAP");
        assertThat(conflicts.get(0).getAttendeeName()).isEmpty();
        assertThat(conflicts.get(0).getDescription()).contains("陈默");
    }

    @Test
    void update_attendeeChangeResolvesNamesAndPreservesStatus() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        request.setAttendeeUserIds(new ArrayList<>(List.of(ATTENDEE, ATTENDEE2)));

        service.update("7001", request);

        ArgumentCaptor<ConfirmationPort.CreateConfirmationCommand> captor =
                ArgumentCaptor.forClass(ConfirmationPort.CreateConfirmationCommand.class);
        verify(confirmationPort).create(captor.capture());
        Map<String, Object> payload = captor.getValue().payload();
        assertThat((List<String>) payload.get("attendeeUserIds")).containsExactly(ATTENDEE, ATTENDEE2);
        @SuppressWarnings("unchecked")
        List<ScheduleAttendeeVO> attendees = (List<ScheduleAttendeeVO>) payload.get("attendees");
        assertThat(attendees).extracting(ScheduleAttendeeVO::getUserId, ScheduleAttendeeVO::getName,
                        ScheduleAttendeeVO::getStatus)
                .containsExactly(tuple(ATTENDEE, "陈默", "ACCEPTED"), tuple(ATTENDEE2, "李四", "INVITED"));
    }

    // =====================================================================
    // 11.7 取消日程
    // =====================================================================

    @Test
    void cancel_successCreatesCalendarDeleteConfirmation() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());

        ConfirmationRefVO vo = service.cancel("7001");

        assertThat(vo.getConfirmationId()).isEqualTo("9001");
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getExpiresAt()).isEqualTo("2026-12-26 06:00:00");

        ArgumentCaptor<ConfirmationPort.CreateConfirmationCommand> captor =
                ArgumentCaptor.forClass(ConfirmationPort.CreateConfirmationCommand.class);
        verify(confirmationPort).create(captor.capture());
        ConfirmationPort.CreateConfirmationCommand command = captor.getValue();
        assertThat(command.confirmationType()).isEqualTo(ConfirmationConfirmationType.CALENDAR_DELETE);
        assertThat(command.title()).isEqualTo("取消日程：产品评审");
        assertThat(command.summary()).contains("取消日程《产品评审》");
        assertThat(command.riskLevel()).isEqualTo(ConfirmationRiskLevel.HIGH);
        assertThat(command.editableFields()).isEmpty();
        assertThat(command.payload()).containsEntry("scheduleId", "7001")
                .containsEntry("version", 1)
                .containsEntry("title", "产品评审")
                .containsEntry("externalEventId", "evt_1");
        assertThat((List<String>) command.payload().get("attendeeUserIds")).containsExactly(ATTENDEE);

        // 不在接口层删除/更新日程，也不直接调用飞书
        verify(scheduleMapper, never()).deleteById(any(Schedule.class));
        verify(scheduleMapper, never()).updateById(any(Schedule.class));
        verifyNoInteractions(feishuCalendarPort);
        verify(auditPort).record(any());
    }

    @Test
    void cancel_nonOrganizerReturnsA0302() {
        Schedule schedule = schedule();
        schedule.setOrganizerId(OTHER_USER_ID);
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);
        assertBiz(() -> service.cancel("7001"), "A0302");
    }

    @Test
    void cancel_alreadyCancelledReturnsA0430() {
        Schedule schedule = schedule();
        schedule.setStatus("CANCELLED");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);
        assertBiz(() -> service.cancel("7001"), "A0430");
    }

    @Test
    void cancel_notFoundReturnsA0420() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.cancel("7001"), "A0420");
    }

    // =====================================================================
    // 11.13 删除日程
    // =====================================================================

    @Test
    void deleteSchedule_successDeletesLocalAndFeishuEvent() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        when(feishuCalendarPort.deleteEvent(eq("evt_1"), anyString()))
                .thenReturn(new FeishuCalendarPort.DeletedEvent("evt_1", true));

        service.deleteSchedule("7001");

        verify(feishuCalendarPort).deleteEvent(eq("evt_1"), anyString());
        verify(scheduleMapper).deleteByIdAndTenant(7001L, TENANT_ID);
        verify(auditPort).record(any());
    }

    @Test
    void deleteSchedule_withoutExternalEventDeletesLocalOnly() {
        Schedule schedule = schedule();
        schedule.setExternalEventId("");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);

        service.deleteSchedule("7001");

        verifyNoInteractions(feishuCalendarPort);
        verify(scheduleMapper).deleteByIdAndTenant(7001L, TENANT_ID);
    }

    @Test
    void deleteSchedule_nonOrganizerReturnsA0302() {
        Schedule schedule = schedule();
        schedule.setOrganizerId(OTHER_USER_ID);
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);
        assertBiz(() -> service.deleteSchedule("7001"), "A0302");
        verify(scheduleMapper, never()).deleteByIdAndTenant(anyLong(), anyLong());
    }

    @Test
    void deleteSchedule_notFoundReturnsA0420() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.deleteSchedule("7001"), "A0420");
    }

    @Test
    void deleteSchedule_feishuDeleteFailureKeepsLocalRecord() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        when(feishuCalendarPort.deleteEvent(eq("evt_1"), anyString()))
                .thenReturn(new FeishuCalendarPort.DeletedEvent("evt_1", false));
        assertBiz(() -> service.deleteSchedule("7001"), "C0201");
        verify(scheduleMapper, never()).deleteByIdAndTenant(anyLong(), anyLong());
    }

    // =====================================================================
    // 11.8 忙闲查询
    // =====================================================================

    private static FreeBusyQuery freeBusyQuery(LocalDateTime from, LocalDateTime to, String... userIds) {
        FreeBusyQuery query = new FreeBusyQuery();
        query.setUserIds(new ArrayList<>(List.of(userIds)));
        query.setStartTime(from);
        query.setEndTime(to);
        return query;
    }

    @Test
    void freeBusy_missingUserIdsReturnsA0401() {
        FreeBusyQuery query = new FreeBusyQuery();
        query.setStartTime(LocalDateTime.of(2026, 12, 1, 0, 0));
        query.setEndTime(LocalDateTime.of(2026, 12, 31, 0, 0));
        assertBiz(() -> service.freeBusy(query), "A0401");
    }

    @Test
    void freeBusy_tooManyUserIdsReturnsA0403() {
        String[] ids = new String[21];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = String.valueOf(1000 + i);
        }
        FreeBusyQuery query = freeBusyQuery(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0), ids);
        assertBiz(() -> service.freeBusy(query), "A0403");
    }

    @Test
    void freeBusy_blankUserIdReturnsA0402() {
        FreeBusyQuery query = freeBusyQuery(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0), ATTENDEE, " ");
        assertBiz(() -> service.freeBusy(query), "A0402");
    }

    @Test
    void freeBusy_missingRangeReturnsA0401() {
        FreeBusyQuery query = new FreeBusyQuery();
        query.setUserIds(new ArrayList<>(List.of(ATTENDEE)));
        assertBiz(() -> service.freeBusy(query), "A0401");
    }

    @Test
    void freeBusy_endBeforeStartReturnsA0402() {
        FreeBusyQuery query = freeBusyQuery(LocalDateTime.of(2026, 12, 31, 0, 0),
                LocalDateTime.of(2026, 12, 1, 0, 0), ATTENDEE);
        assertBiz(() -> service.freeBusy(query), "A0402");
    }

    @Test
    void freeBusy_spanOver31DaysReturnsA0403() {
        FreeBusyQuery query = freeBusyQuery(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2027, 1, 2, 0, 0), ATTENDEE);
        assertBiz(() -> service.freeBusy(query), "A0403");
    }

    @Test
    void freeBusy_successReturnsBusySlotsAndStatuses() {
        OffsetDateTime rangeStart = OffsetDateTime.of(2026, 12, 30, 0, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime rangeEnd = OffsetDateTime.of(2026, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC);
        when(feishuCalendarPort.listFreeBusy(eq(List.of(ATTENDEE, ATTENDEE2)), eq(rangeStart), eq(rangeEnd)))
                .thenReturn(Map.of(ATTENDEE, List.of(
                        new FeishuCalendarPort.BusyRange(OffsetDateTime.of(2026, 12, 30, 5, 0, 0, 0, ZoneOffset.UTC),
                                OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC)),
                        new FeishuCalendarPort.BusyRange(OffsetDateTime.of(2026, 12, 30, 3, 0, 0, 0, ZoneOffset.UTC),
                                OffsetDateTime.of(2026, 12, 30, 4, 0, 0, 0, ZoneOffset.UTC)))));
        FreeBusyQuery query = freeBusyQuery(LocalDateTime.of(2026, 12, 30, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0), ATTENDEE, ATTENDEE2, "999999");

        FreeBusyVO vo = service.freeBusy(query);

        assertThat(vo.getTimeZone()).isEqualTo("GMT");
        assertThat(vo.getUsers()).hasSize(3);
        FreeBusyUserVO busyUser = vo.getUsers().get(0);
        assertThat(busyUser.getUserId()).isEqualTo(ATTENDEE);
        assertThat(busyUser.getUserName()).isEqualTo("陈默");
        assertThat(busyUser.getQueryStatus()).isEqualTo("OK");
        assertThat(busyUser.getBusy()).extracting(slot -> slot.getStartTime() + "~" + slot.getEndTime())
                .containsExactly("2026-12-30 03:00:00~2026-12-30 04:00:00",
                        "2026-12-30 05:00:00~2026-12-30 06:00:00");
        FreeBusyUserVO freeUser = vo.getUsers().get(1);
        assertThat(freeUser.getUserId()).isEqualTo(ATTENDEE2);
        assertThat(freeUser.getUserName()).isEqualTo("李四");
        assertThat(freeUser.getQueryStatus()).isEqualTo("OK");
        assertThat(freeUser.getBusy()).isEmpty();
        FreeBusyUserVO unknownUser = vo.getUsers().get(2);
        assertThat(unknownUser.getUserId()).isEqualTo("999999");
        assertThat(unknownUser.getUserName()).isEmpty();
        assertThat(unknownUser.getQueryStatus()).isEqualTo("NO_PERMISSION");
        assertThat(unknownUser.getBusy()).isEmpty();

        // 未知用户不提交给飞书端口
        verify(feishuCalendarPort).listFreeBusy(eq(List.of(ATTENDEE, ATTENDEE2)), eq(rangeStart), eq(rangeEnd));
    }

    @Test
    void freeBusy_feishuFailureMarksKnownUsersFailedAndUnknownNoPermission() {
        when(feishuCalendarPort.listFreeBusy(anyList(), any(), any()))
                .thenThrow(new RuntimeException("feishu api unavailable"));
        FreeBusyQuery query = freeBusyQuery(LocalDateTime.of(2026, 12, 30, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0), ATTENDEE, "999999");

        FreeBusyVO vo = service.freeBusy(query);

        assertThat(vo.getUsers()).hasSize(2);
        assertThat(vo.getUsers().get(0).getQueryStatus()).isEqualTo("FAILED");
        assertThat(vo.getUsers().get(0).getBusy()).isEmpty();
        assertThat(vo.getUsers().get(1).getQueryStatus()).isEqualTo("NO_PERMISSION");
        assertThat(vo.getUsers().get(1).getBusy()).isEmpty();
    }

    @Test
    void freeBusy_cachesSuccessFor60SecondsAndRefreshesAfterExpiry() {
        when(feishuCalendarPort.listFreeBusy(anyList(), any(), any())).thenReturn(Map.of());
        FreeBusyQuery query = freeBusyQuery(LocalDateTime.of(2026, 12, 30, 0, 0),
                LocalDateTime.of(2026, 12, 31, 0, 0), ATTENDEE);

        service.freeBusy(query);
        doReturn(NOW.plusSeconds(30)).when(service).currentTime();
        service.freeBusy(query);
        verify(feishuCalendarPort, times(1)).listFreeBusy(anyList(), any(), any());

        doReturn(NOW.plusSeconds(61)).when(service).currentTime();
        service.freeBusy(query);
        verify(feishuCalendarPort, times(2)).listFreeBusy(anyList(), any(), any());
    }

    // =====================================================================
    // 11.9 会议室可用性
    // =====================================================================

    @Test
    void roomAvailability_returnsUnavailableWithEmptyRooms() {
        RoomAvailabilityQuery query = new RoomAvailabilityQuery();
        query.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0));
        query.setEndTime(LocalDateTime.of(2026, 12, 30, 7, 0));
        query.setMinCapacity(6);
        query.setBuilding("A 座");

        RoomAvailabilityVO vo = service.roomAvailability(query);

        assertThat(vo.getSourceStatus()).isEqualTo("UNAVAILABLE");
        assertThat(vo.getRooms()).isEmpty();
        verifyNoInteractions(feishuCalendarPort);
        verifyNoInteractions(scheduleMapper);
    }

    @Test
    void roomAvailability_missingTimeReturnsA0401() {
        assertBiz(() -> service.roomAvailability(new RoomAvailabilityQuery()), "A0401");
        RoomAvailabilityQuery onlyStart = new RoomAvailabilityQuery();
        onlyStart.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0));
        assertBiz(() -> service.roomAvailability(onlyStart), "A0401");
    }

    @Test
    void roomAvailability_endBeforeStartReturnsA0402() {
        RoomAvailabilityQuery query = new RoomAvailabilityQuery();
        query.setStartTime(LocalDateTime.of(2026, 12, 30, 7, 0));
        query.setEndTime(LocalDateTime.of(2026, 12, 30, 6, 0));
        assertBiz(() -> service.roomAvailability(query), "A0402");
    }

    // =====================================================================
    // 11.1 自然语言参与人解析
    // =====================================================================

    @Test
    void createDraft_naturalLanguageAttendeesResolvedAndUnmatchedKept() {
        when(textParser.parse(anyString(), any(), any())).thenReturn(new ScheduleTextParser.ParsedSchedule(
                "新人欢迎会", DEC30_START, DEC30_END, null, List.of(), false, List.of("陈默", "Linda")));
        when(userDirectoryPort.resolveByTokens(eq(TENANT), anyCollection())).thenReturn(List.of(
                UserDirectoryPort.UserMatch.matched("陈默", new UserDirectoryPort.UserInfo(
                        ATTENDEE, TENANT, "陈默", "chenmo@example.com", "d-2", "ACTIVE")),
                UserDirectoryPort.UserMatch.notFound("Linda")));
        CreateScheduleDraftRequest request = new CreateScheduleDraftRequest();
        request.setText("下周三下午两点新人欢迎会 参与人 陈默、Linda");

        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getTitle()).isEqualTo("新人欢迎会");
        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getAttendees()).hasSize(2);
        assertThat(vo.getAttendees()).extracting(ScheduleDraftAttendeeVO::getUserId,
                        ScheduleDraftAttendeeVO::getName, ScheduleDraftAttendeeVO::getMatchedFlag,
                        ScheduleDraftAttendeeVO::getAmbiguous)
                .containsExactly(tuple(ATTENDEE, "陈默", true, false), tuple("", "Linda", false, false));
        ArgumentCaptor<AuditPort.AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditPort.AuditEvent.class);
        verify(auditPort).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().detail()).contains("attendees=1/2,unmatched=1,ambiguous=0");
        verify(feishuCalendarPort).listFreeBusy(eq(List.of(ATTENDEE)), eq(DEC30_START), eq(DEC30_END));
    }

    @Test
    void createDraft_structuredAttendeeIdsTakePrecedenceOverParsedTokens() {
        when(textParser.parse(anyString(), any(), any())).thenReturn(new ScheduleTextParser.ParsedSchedule(
                "产品评审", DEC30_START, DEC30_END, null, List.of(), false, List.of("陈默", "Linda")));
        when(userDirectoryPort.resolveByTokens(eq(TENANT), anyCollection())).thenReturn(List.of(
                UserDirectoryPort.UserMatch.matched("陈默", new UserDirectoryPort.UserInfo(
                        ATTENDEE, TENANT, "陈默", "chenmo@example.com", "d-2", "ACTIVE")),
                UserDirectoryPort.UserMatch.notFound("Linda")));
        CreateScheduleDraftRequest request = new CreateScheduleDraftRequest();
        request.setText("下周三产品评审 参与人 陈默、Linda");
        request.setTitle("产品评审");
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0));
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 7, 0));
        request.setAttendeeUserIds(new ArrayList<>(List.of(ATTENDEE)));

        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getAttendees()).hasSize(2);
        assertThat(vo.getAttendees().get(0).getUserId()).isEqualTo(ATTENDEE);
        assertThat(vo.getAttendees().get(0).getMatchedFlag()).isTrue();
        assertThat(vo.getAttendees().get(1).getName()).isEqualTo("Linda");
        assertThat(vo.getAttendees().get(1).getMatchedFlag()).isFalse();
        verify(userDirectoryPort).resolveByTokens(eq(TENANT), eq(List.of("陈默", "Linda")));
    }

    @Test
    void createDraft_ambiguousAttendeeMarkedAndExcludedFromConflictDetection() {
        when(textParser.parse(anyString(), any(), any())).thenReturn(new ScheduleTextParser.ParsedSchedule(
                "评审", DEC30_START, DEC30_END, null, List.of(), false, List.of("张伟")));
        UserDirectoryPort.UserInfo zhangA = new UserDirectoryPort.UserInfo(
                ATTENDEE, TENANT, "张伟", "zhangwei@example.com", "d-2", "ACTIVE");
        UserDirectoryPort.UserInfo zhangB = new UserDirectoryPort.UserInfo(
                ATTENDEE2, TENANT, "张伟", "zhangwei2@example.com", "d-2", "ACTIVE");
        when(userDirectoryPort.resolveByTokens(eq(TENANT), anyCollection()))
                .thenReturn(List.of(UserDirectoryPort.UserMatch.ambiguous("张伟", List.of(zhangA, zhangB))));
        CreateScheduleDraftRequest request = new CreateScheduleDraftRequest();
        request.setText("下周三评审 参与人 张伟");

        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getStatus()).isEqualTo("READY");
        assertThat(vo.getAttendees()).extracting(ScheduleDraftAttendeeVO::getUserId,
                        ScheduleDraftAttendeeVO::getName, ScheduleDraftAttendeeVO::getMatchedFlag,
                        ScheduleDraftAttendeeVO::getAmbiguous)
                .containsExactly(tuple("", "张伟", false, true));
        ArgumentCaptor<ScheduleOverlapQuery> overlapCaptor = ArgumentCaptor.forClass(ScheduleOverlapQuery.class);
        verify(scheduleMapper).selectOverlappingForUsers(overlapCaptor.capture());
        assertThat(overlapCaptor.getValue().userIds()).containsExactly(USER);
        ArgumentCaptor<AuditPort.AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditPort.AuditEvent.class);
        verify(auditPort).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().detail()).contains("attendees=0/1,unmatched=0,ambiguous=1");
    }

    @Test
    void updateDraft_auditDetailIncludesAttendeeStats() {
        ScheduleDraft draft = draft();
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setTitle("产品评审");

        service.updateDraft("5001", request);

        ArgumentCaptor<AuditPort.AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditPort.AuditEvent.class);
        verify(auditPort).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().detail()).contains("attendees=1/1,unmatched=0,ambiguous=0");
    }

    // =====================================================================
    // 需求二 B2-1/B2-2：日程优先级 priority 与描述 description 全链路
    // =====================================================================

    @Test
    void createDraft_defaultsPriorityMediumAndEmptyDescription() {
        CreateScheduleDraftRequest request = structuredRequest();

        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getPriority()).isEqualTo("MEDIUM");
        assertThat(vo.getDescription()).isEmpty();
        ArgumentCaptor<ScheduleDraft> captor = ArgumentCaptor.forClass(ScheduleDraft.class);
        verify(draftMapper).insertDraft(captor.capture());
        assertThat(captor.getValue().getPriority()).isEqualTo("MEDIUM");
        assertThat(captor.getValue().getDescription()).isEmpty();
    }

    @Test
    void createDraft_invalidPriorityReturnsA0402() {
        CreateScheduleDraftRequest request = structuredRequest();
        request.setPriority("HIGHEST");

        assertBiz(() -> service.createDraft(request), "A0402");
        verify(draftMapper, never()).insertDraft(any());
    }

    @Test
    void createDraft_validPriorityPersistedAndDescriptionTruncatedTo1000() {
        CreateScheduleDraftRequest request = structuredRequest();
        request.setPriority("HIGH");
        request.setDescription("x".repeat(1200));

        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getPriority()).isEqualTo("HIGH");
        assertThat(vo.getDescription()).hasSize(1000);
        ArgumentCaptor<ScheduleDraft> captor = ArgumentCaptor.forClass(ScheduleDraft.class);
        verify(draftMapper).insertDraft(captor.capture());
        assertThat(captor.getValue().getPriority()).isEqualTo("HIGH");
        assertThat(captor.getValue().getDescription()).hasSize(1000);
    }

    @Test
    void updateDraft_updatesPriorityAndDescriptionPresence() {
        ScheduleDraft draft = draft();
        draft.setPriority("LOW");
        draft.setDescription("旧描述");
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setPriority("URGENT");
        request.setDescription("新描述");

        ScheduleDraftVO vo = service.updateDraft("5001", request);

        assertThat(vo.getPriority()).isEqualTo("URGENT");
        assertThat(vo.getDescription()).isEqualTo("新描述");
        ArgumentCaptor<ScheduleDraft> captor = ArgumentCaptor.forClass(ScheduleDraft.class);
        verify(draftMapper).updateWithVersion(captor.capture(), eq(0));
        assertThat(captor.getValue().getPriority()).isEqualTo("URGENT");
        assertThat(captor.getValue().getDescription()).isEqualTo("新描述");
    }

    @Test
    void updateDraft_priorityNotProvidedKeepsExistingValue() {
        ScheduleDraft draft = draft();
        draft.setPriority("HIGH");
        draft.setDescription("原描述");
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setDescription("只改描述");

        ScheduleDraftVO vo = service.updateDraft("5001", request);

        assertThat(vo.getPriority()).isEqualTo("HIGH");
        assertThat(vo.getDescription()).isEqualTo("只改描述");
    }

    @Test
    void updateDraft_invalidPriorityReturnsA0402() {
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft());
        UpdateScheduleDraftRequest request = new UpdateScheduleDraftRequest();
        request.setVersion(0);
        request.setPriority("CRITICAL");

        assertBiz(() -> service.updateDraft("5001", request), "A0402");
        verify(draftMapper, never()).updateWithVersion(any(), anyInt());
    }

    @Test
    void submitCreate_payloadIncludesPriorityAndDescription() {
        ScheduleDraft draft = draft();
        draft.setPriority("HIGH");
        draft.setDescription("携带评审材料");
        when(draftMapper.selectActive(TENANT_ID, 5001L)).thenReturn(draft);
        CreateScheduleRequest request = new CreateScheduleRequest();
        request.setDraftId("5001");

        service.submitCreate(request);

        ArgumentCaptor<ConfirmationPort.CreateConfirmationCommand> captor =
                ArgumentCaptor.forClass(ConfirmationPort.CreateConfirmationCommand.class);
        verify(confirmationPort).create(captor.capture());
        assertThat(captor.getValue().payload())
                .containsEntry("priority", "HIGH")
                .containsEntry("description", "携带评审材料");
        assertThat(captor.getValue().editableFields()).contains("priority", "description");
    }

    @Test
    void update_payloadIncludesPriorityAndDescriptionAndRejectsInvalidPriority() {
        Schedule schedule = schedule();
        schedule.setPriority("MEDIUM");
        schedule.setDescription("原描述");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);
        UpdateScheduleRequest request = new UpdateScheduleRequest();
        request.setVersion(1);
        request.setPriority("URGENT");
        request.setDescription("新增议程说明");

        service.update("7001", request);

        ArgumentCaptor<ConfirmationPort.CreateConfirmationCommand> captor =
                ArgumentCaptor.forClass(ConfirmationPort.CreateConfirmationCommand.class);
        verify(confirmationPort).create(captor.capture());
        assertThat(captor.getValue().payload())
                .containsEntry("priority", "URGENT")
                .containsEntry("description", "新增议程说明");
        assertThat(captor.getValue().editableFields()).contains("priority", "description");

        UpdateScheduleRequest invalid = new UpdateScheduleRequest();
        invalid.setVersion(1);
        invalid.setPriority("BAD");
        assertBiz(() -> service.update("7001", invalid), "A0402");
    }

    // =====================================================================
    // 需求二 B2-3：详情返回 relatedMeetingId
    // =====================================================================

    @Test
    void detail_returnsRelatedMeetingIdAndPriorityDescription() {
        Schedule schedule = schedule();
        schedule.setPriority("HIGH");
        schedule.setDescription("季度评审");
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule);
        when(meetingMapper.selectLatestIdByRelatedScheduleId(TENANT_ID, 7001L)).thenReturn(6601L);

        ScheduleVO vo = service.detail("7001");

        assertThat(vo.getRelatedMeetingId()).isEqualTo("6601");
        assertThat(vo.getPriority()).isEqualTo("HIGH");
        assertThat(vo.getDescription()).isEqualTo("季度评审");
    }

    @Test
    void detail_withoutRelatedMeetingReturnsEmptyString() {
        when(scheduleMapper.selectByIdAndTenant(7001L, TENANT_ID)).thenReturn(schedule());
        when(meetingMapper.selectLatestIdByRelatedScheduleId(TENANT_ID, 7001L)).thenReturn(null);

        ScheduleVO vo = service.detail("7001");

        assertThat(vo.getRelatedMeetingId()).isEmpty();
        assertThat(vo.getPriority()).isEqualTo("MEDIUM");
        assertThat(vo.getDescription()).isEmpty();
    }

    // =====================================================================
    // 需求三 B3-1：GET /api/schedules/calendar 周/月/年聚合
    // =====================================================================

    @Test
    void calendar_defaultWeekCrossYearUsesPreferenceTimeZone() {
        List<OffsetDateTime> startTimes = List.of();
        when(scheduleMapper.selectCalendarStartTimes(any())).thenReturn(startTimes);

        ScheduleCalendarVO vo = service.calendar(null, "2026-12-31", null);

        assertThat(vo.getView()).isEqualTo("WEEK");
        assertThat(vo.getTimeZone()).isEqualTo("Asia/Shanghai");
        assertThat(vo.getAnchorDate()).isEqualTo("2026-12-31");
        // 本地 2026-12-28 00:00 ~ 2027-01-04 00:00（Asia/Shanghai）= GMT 2026-12-27 16:00 ~ 2027-01-03 16:00
        assertThat(vo.getRangeStart()).isEqualTo("2026-12-27 16:00:00");
        assertThat(vo.getRangeEnd()).isEqualTo("2027-01-03 16:00:00");
        assertThat(vo.getTotal()).isZero();
        assertThat(vo.getTruncated()).isFalse();
        assertThat(vo.getMonthlyCounts()).isEmpty();
        assertThat(vo.getDailyCounts()).isEmpty();
        assertThat(vo.getItems()).isEmpty();

        ArgumentCaptor<ScheduleCalendarCondition> captor = ArgumentCaptor.forClass(ScheduleCalendarCondition.class);
        verify(scheduleMapper).selectCalendarStartTimes(captor.capture());
        ScheduleCalendarCondition condition = captor.getValue();
        assertThat(condition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(condition.userId()).isEqualTo(USER_ID);
        assertThat(condition.userIdText()).isEqualTo(USER);
        assertThat(condition.rangeStart()).isEqualTo(OffsetDateTime.of(2026, 12, 27, 16, 0, 0, 0, ZoneOffset.UTC));
        assertThat(condition.rangeEnd()).isEqualTo(OffsetDateTime.of(2027, 1, 3, 16, 0, 0, 0, ZoneOffset.UTC));
        verify(scheduleMapper, never()).selectCalendarItems(any());
    }

    @Test
    void calendar_defaultsAnchorTodayInUserTimeZone() {
        when(preferenceService.get()).thenReturn(new PreferencesResponse("zh-CN", "America/Los_Angeles",
                new PreferencesResponse.NotificationChannels(true, false, false),
                new PreferencesResponse.QuietHours(false, "22:00", "08:00"), Map.of()));
        when(scheduleMapper.selectCalendarStartTimes(any())).thenReturn(List.of());

        ScheduleCalendarVO vo = service.calendar(null, null, null);

        // NOW = 2026-12-25 06:00 UTC，洛杉矶（PST, UTC-8）仍是 2026-12-24
        assertThat(vo.getTimeZone()).isEqualTo("America/Los_Angeles");
        assertThat(vo.getAnchorDate()).isEqualTo("2026-12-24");
        assertThat(vo.getRangeStart()).isEqualTo("2026-12-21 08:00:00");
        assertThat(vo.getRangeEnd()).isEqualTo("2026-12-28 08:00:00");
    }

    @Test
    void calendar_explicitTimeZoneOverridesPreference() {
        when(scheduleMapper.selectCalendarStartTimes(any())).thenReturn(List.of());

        ScheduleCalendarVO vo = service.calendar("WEEK", "2026-12-31", "UTC");

        assertThat(vo.getTimeZone()).isEqualTo("UTC");
        assertThat(vo.getRangeStart()).isEqualTo("2026-12-28 00:00:00");
        assertThat(vo.getRangeEnd()).isEqualTo("2027-01-04 00:00:00");
    }

    @Test
    void calendar_monthReturnsFullWeekGridIncludingMax42Days() {
        when(scheduleMapper.selectCalendarStartTimes(any())).thenReturn(List.of());

        ScheduleCalendarVO dec = service.calendar("MONTH", "2026-12-28", "Asia/Shanghai");
        assertThat(dec.getView()).isEqualTo("MONTH");
        assertThat(dec.getAnchorDate()).isEqualTo("2026-12-28");
        // 本地 2026-11-30（周一）~ 2027-01-04（周一）
        assertThat(dec.getRangeStart()).isEqualTo("2026-11-29 16:00:00");
        assertThat(dec.getRangeEnd()).isEqualTo("2027-01-03 16:00:00");

        // 2026-08：8/1 周六所在周周一为 7/27，8/31 周一所在周周日为 9/6，共 42 天
        ScheduleCalendarVO aug = service.calendar("MONTH", "2026-08-15", "Asia/Shanghai");
        assertThat(aug.getRangeStart()).isEqualTo("2026-07-26 16:00:00");
        assertThat(aug.getRangeEnd()).isEqualTo("2026-09-06 16:00:00");
    }

    @Test
    void calendar_yearReturnsTwelveMonthlyCountsAndEmptyItems() {
        List<OffsetDateTime> startTimes = List.of(
                OffsetDateTime.of(2026, 1, 5, 2, 0, 0, 0, ZoneOffset.UTC),   // 本地 2026-01-05 10:00
                OffsetDateTime.of(2026, 1, 31, 17, 0, 0, 0, ZoneOffset.UTC), // 本地 2026-02-01 01:00（跨月）
                OffsetDateTime.of(2026, 12, 27, 17, 0, 0, 0, ZoneOffset.UTC) // 本地 2026-12-28 01:00
        );
        when(scheduleMapper.selectCalendarStartTimes(any())).thenReturn(startTimes);

        ScheduleCalendarVO vo = service.calendar("YEAR", "2026-12-28", "Asia/Shanghai");

        assertThat(vo.getView()).isEqualTo("YEAR");
        assertThat(vo.getRangeStart()).isEqualTo("2025-12-31 16:00:00");
        assertThat(vo.getRangeEnd()).isEqualTo("2026-12-31 16:00:00");
        assertThat(vo.getTotal()).isEqualTo(3);
        assertThat(vo.getTruncated()).isFalse();
        assertThat(vo.getItems()).isEmpty();
        assertThat(vo.getMonthlyCounts()).hasSize(12);
        assertThat(vo.getMonthlyCounts().keySet())
                .containsExactly("01", "02", "03", "04", "05", "06", "07", "08", "09", "10", "11", "12");
        assertThat(vo.getMonthlyCounts())
                .containsEntry("01", 1).containsEntry("02", 1).containsEntry("12", 1)
                .containsEntry("03", 0).containsEntry("11", 0);
        assertThat(vo.getDailyCounts())
                .containsOnlyKeys("2026-01-05", "2026-02-01", "2026-12-28")
                .containsEntry("2026-01-05", 1)
                .containsEntry("2026-02-01", 1)
                .containsEntry("2026-12-28", 1);
        verify(scheduleMapper, never()).selectCalendarItems(any());
    }

    @Test
    void calendar_weekItemsMappedAndCancelledIncludedInItemsAndDailyCounts() {
        OffsetDateTime activeStart = OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime cancelledStart = OffsetDateTime.of(2026, 12, 30, 8, 0, 0, 0, ZoneOffset.UTC);
        when(scheduleMapper.selectCalendarStartTimes(any())).thenReturn(List.of(activeStart, cancelledStart));

        Schedule active = schedule();
        active.setPriority("HIGH");
        active.setLocation("会议室 A");
        active.setAttendees(SCHEDULE_ATTENDEES_JSON);

        Schedule cancelled = schedule();
        cancelled.setId(7002L);
        cancelled.setTitle("已取消评审");
        cancelled.setStartTime(cancelledStart);
        cancelled.setEndTime(cancelledStart.plusHours(1));
        cancelled.setPriority("URGENT");
        cancelled.setStatus("CANCELLED");
        cancelled.setSource("FEISHU");
        cancelled.setSyncStatus("SYNC_FAILED");
        cancelled.setAttendees("[]");
        when(scheduleMapper.selectCalendarItems(any())).thenReturn(List.of(active, cancelled));

        ScheduleCalendarVO vo = service.calendar("WEEK", "2026-12-28", "Asia/Shanghai");

        assertThat(vo.getTotal()).isEqualTo(2);
        assertThat(vo.getTruncated()).isFalse();
        // 两条日程均在本地 2026-12-30 14:00/16:00，CANCELLED 同时计入 items 与 dailyCounts
        assertThat(vo.getDailyCounts()).containsOnlyKeys("2026-12-30").containsEntry("2026-12-30", 2);
        assertThat(vo.getItems()).hasSize(2);

        CalendarScheduleItemVO first = vo.getItems().get(0);
        assertThat(first.getScheduleId()).isEqualTo("7001");
        assertThat(first.getTitle()).isEqualTo("产品评审");
        assertThat(first.getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(first.getEndTime()).isEqualTo("2026-12-30 07:00:00");
        assertThat(first.getPriority()).isEqualTo("HIGH");
        assertThat(first.getStatus()).isEqualTo("ACTIVE");
        assertThat(first.getOrganizerName()).isEqualTo("张三");
        assertThat(first.getLocation()).isEqualTo("会议室 A");
        assertThat(first.getRoomName()).isEmpty();
        assertThat(first.getSource()).isEqualTo("PLATFORM");
        assertThat(first.getSyncStatus()).isEqualTo("SYNCED");
        assertThat(first.getAttendeeCount()).isEqualTo(1);

        CalendarScheduleItemVO second = vo.getItems().get(1);
        assertThat(second.getScheduleId()).isEqualTo("7002");
        assertThat(second.getTitle()).isEqualTo("已取消评审");
        assertThat(second.getPriority()).isEqualTo("URGENT");
        assertThat(second.getStatus()).isEqualTo("CANCELLED");
        assertThat(second.getSource()).isEqualTo("FEISHU");
        assertThat(second.getSyncStatus()).isEqualTo("SYNC_FAILED");
        assertThat(second.getAttendeeCount()).isZero();

        ArgumentCaptor<ScheduleCalendarCondition> captor = ArgumentCaptor.forClass(ScheduleCalendarCondition.class);
        verify(scheduleMapper).selectCalendarItems(captor.capture());
        assertThat(captor.getValue().limit()).isEqualTo(500);
        assertThat(captor.getValue().tenantId()).isEqualTo(TENANT_ID);
        assertThat(captor.getValue().userId()).isEqualTo(USER_ID);
    }

    @Test
    void calendar_inviteStatusReflectsCurrentUserReplyStatus() {
        OffsetDateTime start = OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC);
        when(scheduleMapper.selectCalendarStartTimes(any())).thenReturn(List.of(start));
        Schedule invited = schedule();
        invited.setAttendees("""
                [{"userId":"1938471029384751008","name":"陈默","status":"INVITED"},
                 {"userId":"1938471029384751009","name":"李四","status":"DECLINED"}]
                """);
        when(scheduleMapper.selectCalendarItems(any())).thenReturn(List.of(invited));

        // 被邀请人：待确认返回 INVITED，非参会人返回空
        AuthContext.set(new UserPrincipal(ATTENDEE, TENANT, "d-2", "陈默", "chenmo@example.com",
                Set.of("EMPLOYEE"), Set.of("schedule:read"), 1));
        ScheduleCalendarVO asInvitee = service.calendar("WEEK", "2026-12-28", "Asia/Shanghai");
        assertThat(asInvitee.getItems()).hasSize(1);
        assertThat(asInvitee.getItems().get(0).getInviteStatus()).isEqualTo("INVITED");
        assertThat(asInvitee.getItems().get(0).getUnconfirmedCount()).isEqualTo(1);

        AuthContext.set(new UserPrincipal(OTHER, TENANT, "d-3", "王五", "wangwu@example.com",
                Set.of("EMPLOYEE"), Set.of("schedule:read"), 1));
        ScheduleCalendarVO asOutsider = service.calendar("WEEK", "2026-12-28", "Asia/Shanghai");
        assertThat(asOutsider.getItems()).hasSize(1);
        assertThat(asOutsider.getItems().get(0).getInviteStatus()).isEmpty();
    }

    @Test
    void calendar_truncatesItemsAt500WithRealTotal() {
        List<OffsetDateTime> startTimes = new ArrayList<>();
        OffsetDateTime base = OffsetDateTime.of(2026, 12, 30, 1, 0, 0, 0, ZoneOffset.UTC);
        for (int i = 0; i < 502; i++) {
            startTimes.add(base.plusMinutes(i));
        }
        when(scheduleMapper.selectCalendarStartTimes(any())).thenReturn(startTimes);
        List<Schedule> rows = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            Schedule row = schedule();
            row.setId(8000L + i);
            row.setStartTime(base.plusMinutes(i));
            row.setEndTime(base.plusMinutes(i + 1));
            rows.add(row);
        }
        when(scheduleMapper.selectCalendarItems(any())).thenReturn(rows);

        ScheduleCalendarVO vo = service.calendar("WEEK", "2026-12-28", "Asia/Shanghai");

        assertThat(vo.getTotal()).isEqualTo(502);
        assertThat(vo.getTruncated()).isTrue();
        assertThat(vo.getItems()).hasSize(500);
        ArgumentCaptor<ScheduleCalendarCondition> captor = ArgumentCaptor.forClass(ScheduleCalendarCondition.class);
        verify(scheduleMapper).selectCalendarItems(captor.capture());
        assertThat(captor.getValue().limit()).isEqualTo(500);
    }

    @Test
    void calendar_invalidParametersReturnA0402() {
        assertBiz(() -> service.calendar("DAY", "2026-12-28", "Asia/Shanghai"), "A0402");
        assertBiz(() -> service.calendar("WEEK", "2026/12/28", "Asia/Shanghai"), "A0402");
        assertBiz(() -> service.calendar("WEEK", "2026-13-01", "Asia/Shanghai"), "A0402");
        assertBiz(() -> service.calendar("WEEK", "2026-12-28", "Mars/Olympus"), "A0402");
        assertBiz(() -> service.calendar("WEEK", "2026-12-28", "A".repeat(65)), "A0402");
        verify(scheduleMapper, never()).selectCalendarStartTimes(any());
        verify(scheduleMapper, never()).selectCalendarItems(any());
    }

    // =====================================================================
    // 11.11 / 11.12 会议位置字典
    // =====================================================================

    @Test
    void listMeetingRooms_returnsActiveRoomsOfCurrentTenant() {
        MeetingRoom room = new MeetingRoom();
        room.setId(101L);
        room.setTenantId(TENANT_ID);
        room.setName("会议室A");
        room.setStatus("ACTIVE");
        when(meetingRoomMapper.selectActiveByTenant(TENANT_ID)).thenReturn(List.of(room));

        List<com.yushou.api.modules.schedule.vo.MeetingRoomVO> rooms = service.listMeetingRooms();

        assertThat(rooms).hasSize(1);
        assertThat(rooms.get(0).getRoomId()).isEqualTo("101");
        assertThat(rooms.get(0).getName()).isEqualTo("会议室A");
        assertThat(rooms.get(0).getAvailableFlag()).isTrue();
    }

    @Test
    void createMeetingRoom_trimsNameAndRejectsDuplicate() {
        MeetingRoom created = new MeetingRoom();
        created.setId(102L);
        created.setTenantId(TENANT_ID);
        created.setName("谈判室");
        created.setStatus("ACTIVE");
        when(meetingRoomMapper.insertRoom(any())).thenReturn(1);

        CreateMeetingRoomRequest request = new CreateMeetingRoomRequest();
        request.setName("  谈判室  ");
        var vo = service.createMeetingRoom(request);
        assertThat(vo.getRoomId()).isNotBlank();
        assertThat(vo.getName()).isEqualTo("谈判室");

        MeetingRoom existing = new MeetingRoom();
        existing.setId(103L);
        existing.setName("谈判室");
        when(meetingRoomMapper.selectByName(TENANT_ID, "谈判室")).thenReturn(existing);
        CreateMeetingRoomRequest dup = new CreateMeetingRoomRequest();
        dup.setName("谈判室");
        assertBiz(() -> service.createMeetingRoom(dup), "A0430");
    }

    @Test
    void createDraft_withRoomIdAssociatesRoomNameAndLocation() {
        MeetingRoom room = new MeetingRoom();
        room.setId(101L);
        room.setTenantId(TENANT_ID);
        room.setName("会议室A");
        room.setStatus("ACTIVE");
        when(meetingRoomMapper.selectActiveById(TENANT_ID, 101L)).thenReturn(room);

        CreateScheduleDraftRequest request = structuredRequest();
        request.setLocation(null);
        request.setRoomId("101");
        ScheduleDraftVO vo = service.createDraft(request);

        assertThat(vo.getRoomId()).isEqualTo("101");
        assertThat(vo.getRoomName()).isEqualTo("会议室A");
        assertThat(vo.getLocation()).isEqualTo("会议室A");
    }

    @Test
    void createDraft_withUnknownRoomIdReturnsA0402() {
        CreateScheduleDraftRequest request = structuredRequest();
        request.setRoomId("999");
        assertBiz(() -> service.createDraft(request), "A0402");
        verify(draftMapper, never()).insertDraft(any());
    }

}
