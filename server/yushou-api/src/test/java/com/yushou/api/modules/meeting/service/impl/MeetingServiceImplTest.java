package com.yushou.api.modules.meeting.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.AuditPort;
import com.yushou.api.modules.common.port.ConfirmationPort;
import com.yushou.api.modules.common.port.FileServicePort;
import com.yushou.api.modules.common.port.TaskPort;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.common.vo.TaskAcceptedVO;
import com.yushou.api.modules.common.vo.TranscriptionAcceptedVO;
import com.yushou.api.modules.meeting.dto.CreateMeetingRequest;
import com.yushou.api.modules.meeting.dto.DistributeMinutesRequest;
import com.yushou.api.modules.meeting.dto.GenerateMinutesRequest;
import com.yushou.api.modules.meeting.dto.MeetingListQuery;
import com.yushou.api.modules.meeting.dto.StartTranscriptionRequest;
import com.yushou.api.modules.meeting.dto.UpdateMinutesRequest;
import com.yushou.api.modules.meeting.dto.UpdateSpeakersRequest;
import com.yushou.api.modules.meeting.vo.MeetingVO;
import com.yushou.api.modules.meeting.vo.MinuteActionItemVO;
import com.yushou.api.modules.meeting.vo.MinuteResolutionVO;
import com.yushou.api.modules.meeting.vo.MinutesVO;
import com.yushou.api.modules.meeting.vo.MinutesVersionVO;
import com.yushou.api.modules.meeting.vo.ParticipantVO;
import com.yushou.api.modules.meeting.vo.SpeakerCorrectionVO;
import com.yushou.api.modules.meeting.vo.TranscriptSegmentVO;
import com.yushou.api.modules.meeting.vo.TranscriptSpeakerVO;
import com.yushou.api.modules.meeting.vo.TranscriptVO;
import com.yushou.api.modules.support.ContractTestSupport;
import com.yushou.api.support.RoleBasedDataScope;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.MeetingMapper;
import com.yushou.mapper.MeetingMinuteMapper;
import com.yushou.mapper.MeetingMinuteVersionMapper;
import com.yushou.mapper.MeetingTranscriptionMapper;
import com.yushou.mapper.TranscriptSegmentMapper;
import com.yushou.mapper.condition.MeetingListCondition;
import com.yushou.model.entity.Meeting;
import com.yushou.model.entity.MeetingMinute;
import com.yushou.model.entity.MeetingMinuteVersion;
import com.yushou.model.entity.MeetingTranscription;
import com.yushou.model.entity.TranscriptSegment;
import com.yushou.model.enums.ConfirmationConfirmationType;
import com.yushou.model.enums.ConfirmationRiskLevel;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 第十章会议纪要（10.1~10.11）业务单测：Mapper 与外部端口全部 Mockito 桩，
 * 覆盖状态机、权限、参数校验、乐观锁、版本记录与确认单载荷。
 */
class MeetingServiceImplTest {

    private static final long TENANT_ID = 1938471029384750000L;
    private static final long USER_ID = 1938471029384751001L;
    private static final long OTHER_USER_ID = 1938471029384751099L;
    private static final String TENANT = String.valueOf(TENANT_ID);
    private static final String USER = String.valueOf(USER_ID);
    private static final String OTHER = String.valueOf(OTHER_USER_ID);
    private static final long MEETING_ID = 1001L;
    private static final long MINUTE_ID = 3001L;

    private static final String PARTICIPANTS_JSON = """
            [{"participantId":"p1","userId":"1938471029384751001","name":"张三","email":"zhangsan@example.com","attendeeType":"INTERNAL"},
             {"participantId":"p2","userId":"","name":"","email":"guest@example.com","attendeeType":"EXTERNAL"}]
            """;

    private MeetingMapper meetingMapper;
    private MeetingTranscriptionMapper transcriptionMapper;
    private TranscriptSegmentMapper segmentMapper;
    private MeetingMinuteMapper minuteMapper;
    private MeetingMinuteVersionMapper minuteVersionMapper;
    private TaskPort taskPort;
    private ConfirmationPort confirmationPort;
    private FileServicePort fileServicePort;
    private UserDirectoryPort userDirectoryPort;
    private AuditPort auditPort;
    private ObjectMapper objectMapper;
    private MeetingServiceImpl service;

    @BeforeEach
    void setUp() {
        meetingMapper = mock(MeetingMapper.class);
        transcriptionMapper = mock(MeetingTranscriptionMapper.class);
        segmentMapper = mock(TranscriptSegmentMapper.class);
        minuteMapper = mock(MeetingMinuteMapper.class);
        minuteVersionMapper = mock(MeetingMinuteVersionMapper.class);
        taskPort = mock(TaskPort.class);
        confirmationPort = mock(ConfirmationPort.class);
        fileServicePort = mock(FileServicePort.class);
        userDirectoryPort = mock(UserDirectoryPort.class);
        auditPort = mock(AuditPort.class);
        objectMapper = ContractTestSupport.objectMapper();
        service = new MeetingServiceImpl(meetingMapper, transcriptionMapper, segmentMapper, minuteMapper,
                minuteVersionMapper, taskPort, confirmationPort, fileServicePort, userDirectoryPort,
                auditPort, new RoleBasedDataScope(), objectMapper);
        AuthContext.set(new UserPrincipal(USER, TENANT, "d-1", "张三", "zhangsan@example.com",
                Set.of("EMPLOYEE"), Set.of("meeting:read", "meeting:manage"), 1));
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

    private static void assertBiz(ThrowableAssert.ThrowingCallable call, String errorCode, String userTip) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(errorCode);
                    assertThat(e.getUserTip()).isEqualTo(userTip);
                });
    }

    private Meeting visibleMeeting() {
        Meeting meeting = new Meeting();
        meeting.setId(MEETING_ID);
        meeting.setTenantId(TENANT_ID);
        meeting.setCreatorId(USER_ID);
        meeting.setHostId(USER_ID);
        meeting.setTitle("产品评审会");
        meeting.setStartTime(OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC));
        meeting.setEndTime(OffsetDateTime.of(2026, 12, 30, 7, 0, 0, 0, ZoneOffset.UTC));
        meeting.setLocation("会议室 A");
        meeting.setAgenda("评审 V2 范围");
        meeting.setParticipants(PARTICIPANTS_JSON);
        meeting.setParticipantCount(2);
        meeting.setHostName("张三");
        meeting.setTemplateId(77L);
        meeting.setCalendarEventId("");
        meeting.setStatus("CREATED");
        meeting.setFailedReason("{}");
        meeting.setCreatedAt(OffsetDateTime.of(2026, 12, 23, 7, 0, 0, 0, ZoneOffset.UTC));
        meeting.setUpdatedAt(OffsetDateTime.of(2026, 12, 23, 7, 0, 0, 0, ZoneOffset.UTC));
        return meeting;
    }

    private MeetingMinute minute(long id, String status, int version, String summary) {
        MeetingMinute minute = new MeetingMinute();
        minute.setId(id);
        minute.setTenantId(TENANT_ID);
        minute.setMeetingId(MEETING_ID);
        minute.setStatus(status);
        minute.setVersion(version);
        minute.setTemplateId(77L);
        minute.setSummary(summary);
        minute.setKeyPoints("[\"V2 范围冻结\"]");
        minute.setResolutions("[]");
        minute.setActionItems("[]");
        minute.setConfirmedByName("");
        minute.setCreatedAt(OffsetDateTime.of(2026, 12, 23, 7, 40, 12, 0, ZoneOffset.UTC));
        minute.setUpdatedAt(OffsetDateTime.of(2026, 12, 23, 7, 41, 3, 0, ZoneOffset.UTC));
        return minute;
    }

    private MeetingTranscription transcription(long id, String status, int progress) {
        MeetingTranscription transcription = new MeetingTranscription();
        transcription.setId(id);
        transcription.setTenantId(TENANT_ID);
        transcription.setMeetingId(MEETING_ID);
        transcription.setSource("UPLOAD");
        transcription.setLanguage("auto");
        transcription.setStatus(status);
        transcription.setProgress(progress);
        transcription.setDurationMs(120000L);
        transcription.setSpeakers("[]");
        transcription.setFailedReason("{}");
        transcription.setUpdatedAt(OffsetDateTime.of(2026, 12, 23, 7, 30, 0, 0, ZoneOffset.UTC));
        return transcription;
    }

    private UserDirectoryPort.UserInfo userInfo(String id, String name, String email) {
        return new UserDirectoryPort.UserInfo(id, TENANT, name, email, "d-2", "ACTIVE");
    }

    private void stubMeeting(Meeting meeting) {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting);
    }

    // =====================================================================
    // 鉴权
    // =====================================================================

    @Test
    void missingAuthContextReturnsA0201() {
        AuthContext.clear();
        assertBiz(() -> service.detail("1001"), "A0201");
    }

    @Test
    void invalidUserIdInTokenReturnsA0202() {
        AuthContext.set(new UserPrincipal("not-a-number", TENANT, "d-1", "张三", "zhangsan@example.com",
                Set.of(), Set.of(), 1));
        assertBiz(() -> service.detail("1001"), "A0202");
    }

    // =====================================================================
    // 10.1 创建会议
    // =====================================================================

    @Test
    void create_persistsMeetingWithInternalAndExternalParticipants() {
        when(userDirectoryPort.findByIds(eq(TENANT), anyCollection()))
                .thenReturn(List.of(userInfo("2001", "李四", "lisi@example.com")));
        CreateMeetingRequest request = new CreateMeetingRequest();
        request.setTitle(" 产品评审会 ");
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0, 0));
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 7, 0, 0));
        request.setLocation("会议室 A");
        request.setAgenda("评审 V2 范围");
        request.setParticipantUserIds(List.of("2001"));
        request.setParticipantEmails(List.of("guest@example.com", "GUEST@example.com"));
        request.setTemplateId("123");
        request.setRelatedScheduleId("456");

        MeetingVO vo = service.create(request);

        ArgumentCaptor<Meeting> captor = ArgumentCaptor.forClass(Meeting.class);
        verify(meetingMapper).insert(captor.capture());
        Meeting saved = captor.getValue();
        assertThat(saved.getId()).isPositive();
        assertThat(saved.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(saved.getCreatorId()).isEqualTo(USER_ID);
        assertThat(saved.getHostId()).isEqualTo(USER_ID);
        assertThat(saved.getHostName()).isEqualTo("张三");
        assertThat(saved.getTitle()).isEqualTo("产品评审会");
        assertThat(saved.getStartTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC));
        assertThat(saved.getEndTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 7, 0, 0, 0, ZoneOffset.UTC));
        assertThat(saved.getLocation()).isEqualTo("会议室 A");
        assertThat(saved.getAgenda()).isEqualTo("评审 V2 范围");
        assertThat(saved.getParticipantCount()).isEqualTo(2);
        assertThat(saved.getTemplateId()).isEqualTo(123L);
        assertThat(saved.getRelatedScheduleId()).isEqualTo(456L);
        assertThat(saved.getStatus()).isEqualTo("CREATED");
        assertThat(saved.getFailedReason()).isEqualTo("{}");
        List<ParticipantVO> savedParticipants = readParticipants(saved.getParticipants());
        assertThat(savedParticipants).hasSize(2);
        assertThat(savedParticipants.get(0).getUserId()).isEqualTo("2001");
        assertThat(savedParticipants.get(0).getName()).isEqualTo("李四");
        assertThat(savedParticipants.get(0).getEmail()).isEqualTo("lisi@example.com");
        assertThat(savedParticipants.get(0).getAttendeeType()).isEqualTo("INTERNAL");
        assertThat(savedParticipants.get(0).getParticipantId()).isNotBlank();
        assertThat(savedParticipants.get(1).getUserId()).isEmpty();
        assertThat(savedParticipants.get(1).getEmail()).isEqualTo("guest@example.com");
        assertThat(savedParticipants.get(1).getAttendeeType()).isEqualTo("EXTERNAL");

        assertThat(vo.getMeetingId()).isEqualTo(String.valueOf(saved.getId()));
        assertThat(vo.getTitle()).isEqualTo("产品评审会");
        assertThat(vo.getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(vo.getEndTime()).isEqualTo("2026-12-30 07:00:00");
        assertThat(vo.getParticipants()).hasSize(2);
        assertThat(vo.getParticipantCount()).isEqualTo(2);
        assertThat(vo.getStatus()).isEqualTo("CREATED");
        assertThat(vo.getHostId()).isEqualTo(USER);
        assertThat(vo.getTemplateId()).isEqualTo("123");
        assertThat(vo.getRelatedScheduleId()).isEqualTo("456");
        assertThat(vo.getFailedReason().getErrorCode()).isNull();

        ArgumentCaptor<AuditPort.AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditPort.AuditEvent.class);
        verify(auditPort).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().action()).isEqualTo("meeting.create");
        assertThat(auditCaptor.getValue().resourceType()).isEqualTo("MEETING");
        assertThat(auditCaptor.getValue().resourceId()).isEqualTo(String.valueOf(saved.getId()));
    }

    @Test
    void create_endTimeNotAfterStartTimeReturnsA0402() {
        CreateMeetingRequest request = new CreateMeetingRequest();
        request.setTitle("评审");
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0, 0));
        request.setEndTime(LocalDateTime.of(2026, 12, 30, 6, 0, 0));
        assertBiz(() -> service.create(request), "A0402");
        verify(meetingMapper, never()).insert(any(Meeting.class));
    }

    @Test
    void create_unknownParticipantUserReturnsA0402() {
        when(userDirectoryPort.findByIds(eq(TENANT), anyCollection())).thenReturn(List.of());
        CreateMeetingRequest request = new CreateMeetingRequest();
        request.setTitle("评审");
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0, 0));
        request.setParticipantUserIds(List.of("2001"));
        assertBiz(() -> service.create(request), "A0402");
        verify(meetingMapper, never()).insert(any(Meeting.class));
    }

    @Test
    void create_invalidTemplateIdReturnsA0402() {
        CreateMeetingRequest request = new CreateMeetingRequest();
        request.setTitle("评审");
        request.setStartTime(LocalDateTime.of(2026, 12, 30, 6, 0, 0));
        request.setTemplateId("tpl-1");
        assertBiz(() -> service.create(request), "A0402");
        verify(meetingMapper, never()).insert(any(Meeting.class));
    }

    // =====================================================================
    // 10.2 会议列表
    // =====================================================================

    @Test
    void list_escapesKeywordClampsPageAndMapsBriefs() {
        OffsetDateTime from = OffsetDateTime.of(2026, 12, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime to = OffsetDateTime.of(2026, 12, 31, 23, 59, 59, 0, ZoneOffset.UTC);
        ArgumentCaptor<MeetingListCondition> countCaptor = ArgumentCaptor.forClass(MeetingListCondition.class);
        when(meetingMapper.countVisible(countCaptor.capture())).thenReturn(25L);
        Meeting listed = visibleMeeting();
        listed.setParticipantCount(5);
        when(meetingMapper.selectVisiblePage(any())).thenReturn(List.of(listed));
        MeetingTranscription latest = transcription(2001L, "PROCESSING", 40);
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(latest);
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "DRAFT", 2, "摘要"));

        MeetingListQuery query = new MeetingListQuery();
        query.setKeyword(" 100%_! ");
        query.setStatus("CREATED");
        query.setStartTimeFrom(LocalDateTime.of(2026, 12, 1, 0, 0, 0));
        query.setStartTimeTo(LocalDateTime.of(2026, 12, 31, 23, 59, 59));
        query.setPageNum(5);
        query.setPageSize(20);
        query.setSortBy("createdAt");
        query.setSortOrder("ASC");

        PageResult<MeetingVO> result = service.list(query);

        assertThat(result.getTotal()).isEqualTo(25);
        assertThat(result.getPageNum()).isEqualTo(2);
        assertThat(result.getPageSize()).isEqualTo(20);
        assertThat(result.getPages()).isEqualTo(2);
        assertThat(result.getList()).hasSize(1);
        MeetingVO vo = result.getList().get(0);
        assertThat(vo.getMeetingId()).isEqualTo("1001");
        assertThat(vo.getParticipants()).isEmpty();
        assertThat(vo.getParticipantCount()).isEqualTo(5);
        assertThat(vo.getStartTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(vo.getTranscription().getTranscriptionId()).isEqualTo("2001");
        assertThat(vo.getTranscription().getStatus()).isEqualTo("PROCESSING");
        assertThat(vo.getTranscription().getProgress()).isEqualTo(40);
        assertThat(vo.getMinutes().getMinutesId()).isEqualTo("3001");
        assertThat(vo.getMinutes().getVersion()).isEqualTo(2);

        ArgumentCaptor<MeetingListCondition> pageCaptor = ArgumentCaptor.forClass(MeetingListCondition.class);
        verify(meetingMapper).selectVisiblePage(pageCaptor.capture());
        MeetingListCondition countCondition = countCaptor.getValue();
        assertThat(countCondition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(countCondition.userId()).isEqualTo(USER_ID);
        assertThat(countCondition.userIdText()).isEqualTo(USER);
        assertThat(countCondition.keywordPattern()).isEqualTo("%100!%!_!!%");
        assertThat(countCondition.status()).isEqualTo("CREATED");
        assertThat(countCondition.startFrom()).isEqualTo(from);
        assertThat(countCondition.startTo()).isEqualTo(to);
        MeetingListCondition pageCondition = pageCaptor.getValue();
        assertThat(pageCondition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(pageCondition.sortBy()).isEqualTo("createdAt");
        assertThat(pageCondition.asc()).isTrue();
        assertThat(pageCondition.limit()).isEqualTo(20);
        assertThat(pageCondition.offset()).isEqualTo(20L);
    }

    @Test
    void list_zeroTotalReturnsEmptyPageWithoutQueryingRows() {
        when(meetingMapper.countVisible(any())).thenReturn(0L);
        PageResult<MeetingVO> result = service.list(new MeetingListQuery());
        assertThat(result.getTotal()).isZero();
        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getList()).isEmpty();
        verify(meetingMapper, never()).selectVisiblePage(any());
    }

    @Test
    void list_unsupportedSortByReturnsA0402() {
        MeetingListQuery query = new MeetingListQuery();
        query.setSortBy("title");
        assertBiz(() -> service.list(query), "A0402");
    }

    // =====================================================================
    // 10.3 会议详情
    // =====================================================================

    @Test
    void detail_visibleParticipantCanReadWithBriefs() {
        Meeting meeting = visibleMeeting();
        meeting.setCreatorId(OTHER_USER_ID);
        meeting.setHostId(OTHER_USER_ID);
        stubMeeting(meeting);
        MeetingTranscription latest = transcription(2001L, "PROCESSING", 40);
        latest.setSource("FEISHU_MINUTES");
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(latest);
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "DRAFT", 2, "纪要摘要"));

        MeetingVO vo = service.detail("1001");

        assertThat(vo.getParticipants()).hasSize(2);
        assertThat(vo.getParticipants().get(0).getUserId()).isEqualTo(USER);
        assertThat(vo.getParticipants().get(1).getAttendeeType()).isEqualTo("EXTERNAL");
        assertThat(vo.getHostId()).isEqualTo(OTHER);
        assertThat(vo.getTitle()).isEqualTo("产品评审会");
        assertThat(vo.getTranscription().getTranscriptionId()).isEqualTo("2001");
        assertThat(vo.getTranscription().getSource()).isEqualTo("FEISHU_MINUTES");
        assertThat(vo.getTranscription().getStatus()).isEqualTo("PROCESSING");
        assertThat(vo.getTranscription().getProgress()).isEqualTo(40);
        assertThat(vo.getMinutes().getMinutesId()).isEqualTo("3001");
        assertThat(vo.getMinutes().getStatus()).isEqualTo("DRAFT");
        assertThat(vo.getMinutes().getVersion()).isEqualTo(2);
        assertThat(vo.getFailedReason().getErrorCode()).isNull();
    }

    @Test
    void detail_notVisibleReturnsA0302() {
        Meeting meeting = visibleMeeting();
        meeting.setCreatorId(OTHER_USER_ID);
        meeting.setHostId(OTHER_USER_ID);
        meeting.setParticipants("[{\"participantId\":\"p2\",\"userId\":\"\",\"name\":\"\","
                + "\"email\":\"guest@example.com\",\"attendeeType\":\"EXTERNAL\"}]");
        stubMeeting(meeting);
        assertBiz(() -> service.detail("1001"), "A0302");
    }

    @Test
    void detail_notFoundReturnsA0420() {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.detail("1001"), "A0420");
    }

    @Test
    void detail_invalidMeetingIdReturnsA0402() {
        assertBiz(() -> service.detail("abc"), "A0402");
        verify(meetingMapper, never()).selectActive(anyLong(), anyLong());
    }

    // =====================================================================
    // 10.4 发起语音转写
    // =====================================================================

    @Test
    void startTranscription_feishuMinutesCreatesTaskAndTranscription() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectInProgress(TENANT_ID, MEETING_ID)).thenReturn(null);
        when(taskPort.createTask(any(TaskPort.CreateTaskCommand.class)))
                .thenReturn(new TaskPort.TaskCreated("9001", "CREATED"));
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("FEISHU_MINUTES");
        request.setMinutesToken(" tok-abc ");
        request.setHotWords(List.of("御助手", " 御助手 ", "纪要"));

        TranscriptionAcceptedVO vo = service.startTranscription("1001", request);

        assertThat(vo.getTaskId()).isEqualTo("9001");
        assertThat(vo.getStatus()).isEqualTo("CREATED");
        assertThat(vo.getTranscriptionId()).isNotBlank();

        ArgumentCaptor<MeetingTranscription> captor = ArgumentCaptor.forClass(MeetingTranscription.class);
        verify(transcriptionMapper).insertTranscription(captor.capture());
        MeetingTranscription inserted = captor.getValue();
        assertThat(String.valueOf(inserted.getId())).isEqualTo(vo.getTranscriptionId());
        assertThat(inserted.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(inserted.getMeetingId()).isEqualTo(MEETING_ID);
        assertThat(inserted.getSource()).isEqualTo("FEISHU_MINUTES");
        assertThat(inserted.getMinutesToken()).isEqualTo("tok-abc");
        assertThat(inserted.getFileId()).isNull();
        assertThat(inserted.getLanguage()).isEqualTo("auto");
        assertThat(inserted.getHotWords()).isEqualTo("[\"御助手\",\"纪要\"]");
        assertThat(inserted.getTaskId()).isEqualTo(9001L);
        assertThat(inserted.getCreatedBy()).isEqualTo(USER_ID);

        verify(meetingMapper).updateStatus(MEETING_ID, TENANT_ID, "TRANSCRIBING", "{}");
        ArgumentCaptor<TaskPort.CreateTaskCommand> taskCaptor =
                ArgumentCaptor.forClass(TaskPort.CreateTaskCommand.class);
        verify(taskPort).createTask(taskCaptor.capture());
        TaskPort.CreateTaskCommand command = taskCaptor.getValue();
        assertThat(command.scene()).isEqualTo("MEETING_MINUTES");
        assertThat(command.tenantId()).isEqualTo(TENANT);
        assertThat(command.userId()).isEqualTo(USER);
        assertThat(command.title()).startsWith("语音转写：产品评审会");
        assertThat(command.input())
                .containsEntry("operation", "TRANSCRIPTION")
                .containsEntry("meetingId", "1001")
                .containsEntry("transcriptionId", vo.getTranscriptionId())
                .containsEntry("source", "FEISHU_MINUTES")
                .containsEntry("minutesToken", "tok-abc")
                .containsEntry("language", "auto");
        verify(auditPort).record(any(AuditPort.AuditEvent.class));
    }

    @Test
    void startTranscription_uploadValidatesAudioFileAndStoresFileId() {
        stubMeeting(visibleMeeting());
        when(fileServicePort.findById(TENANT, "5001")).thenReturn(Optional.of(
                new FileServicePort.FileMeta("5001", "meeting.mp3", "audio/mpeg", 1024L,
                        "AVAILABLE", "MEETING_AUDIO")));
        when(transcriptionMapper.selectInProgress(TENANT_ID, MEETING_ID)).thenReturn(null);
        when(taskPort.createTask(any(TaskPort.CreateTaskCommand.class)))
                .thenReturn(new TaskPort.TaskCreated("9002", "CREATED"));
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("UPLOAD");
        request.setFileId("5001");
        request.setLanguage("zh");

        TranscriptionAcceptedVO vo = service.startTranscription("1001", request);

        assertThat(vo.getTaskId()).isEqualTo("9002");
        ArgumentCaptor<MeetingTranscription> captor = ArgumentCaptor.forClass(MeetingTranscription.class);
        verify(transcriptionMapper).insertTranscription(captor.capture());
        MeetingTranscription inserted = captor.getValue();
        assertThat(inserted.getSource()).isEqualTo("UPLOAD");
        assertThat(inserted.getFileId()).isEqualTo(5001L);
        assertThat(inserted.getMinutesToken()).isEmpty();
        assertThat(inserted.getLanguage()).isEqualTo("zh");
        assertThat(inserted.getHotWords()).isEqualTo("[]");
        assertThat(inserted.getTaskId()).isEqualTo(9002L);
        verify(fileServicePort).findById(TENANT, "5001");
        verify(meetingMapper).updateStatus(MEETING_ID, TENANT_ID, "TRANSCRIBING", "{}");
    }

    @Test
    void startTranscription_uploadMissingFileIdReturnsA0401() {
        stubMeeting(visibleMeeting());
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("UPLOAD");
        assertBiz(() -> service.startTranscription("1001", request), "A0401");
        verify(taskPort, never()).createTask(any());
    }

    @Test
    void startTranscription_feishuMissingTokenReturnsA0401() {
        stubMeeting(visibleMeeting());
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("FEISHU_MINUTES");
        assertBiz(() -> service.startTranscription("1001", request), "A0401");
        verify(taskPort, never()).createTask(any());
    }

    @Test
    void startTranscription_fileNotMeetingAudioReturnsA0410() {
        stubMeeting(visibleMeeting());
        when(fileServicePort.findById(TENANT, "5001")).thenReturn(Optional.of(
                new FileServicePort.FileMeta("5001", "meeting.mp3", "audio/mpeg", 1024L,
                        "AVAILABLE", "ATTACHMENT")));
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("UPLOAD");
        request.setFileId("5001");
        assertBiz(() -> service.startTranscription("1001", request), "A0410");
    }

    @Test
    void startTranscription_fileTooLargeReturnsA0404() {
        stubMeeting(visibleMeeting());
        when(fileServicePort.findById(TENANT, "5001")).thenReturn(Optional.of(
                new FileServicePort.FileMeta("5001", "meeting.m4a", "audio/mp4", 200L * 1024 * 1024 + 1,
                        "AVAILABLE", "MEETING_AUDIO")));
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("UPLOAD");
        request.setFileId("5001");
        assertBiz(() -> service.startTranscription("1001", request), "A0404");
    }

    @Test
    void startTranscription_fileRejectedReturnsA0421() {
        stubMeeting(visibleMeeting());
        when(fileServicePort.findById(TENANT, "5001")).thenReturn(Optional.of(
                new FileServicePort.FileMeta("5001", "meeting.wav", "audio/wav", 1024L,
                        "REJECTED", "MEETING_AUDIO")));
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("UPLOAD");
        request.setFileId("5001");
        assertBiz(() -> service.startTranscription("1001", request), "A0421");
    }

    @Test
    void startTranscription_unsupportedAudioFormatReturnsA0410() {
        stubMeeting(visibleMeeting());
        when(fileServicePort.findById(TENANT, "5001")).thenReturn(Optional.of(
                new FileServicePort.FileMeta("5001", "meeting.txt", "text/plain", 1024L,
                        "AVAILABLE", "MEETING_AUDIO")));
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("UPLOAD");
        request.setFileId("5001");
        assertBiz(() -> service.startTranscription("1001", request), "A0410");
    }

    @Test
    void startTranscription_fileNotFoundReturnsA0420() {
        stubMeeting(visibleMeeting());
        when(fileServicePort.findById(TENANT, "5001")).thenReturn(Optional.empty());
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("UPLOAD");
        request.setFileId("5001");
        assertBiz(() -> service.startTranscription("1001", request), "A0420");
    }

    @Test
    void startTranscription_inProgressReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectInProgress(TENANT_ID, MEETING_ID))
                .thenReturn(transcription(2001L, "PROCESSING", 30));
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("FEISHU_MINUTES");
        request.setMinutesToken("tok");
        assertBiz(() -> service.startTranscription("1001", request), "A0430");
        verify(taskPort, never()).createTask(any());
        verify(transcriptionMapper, never()).insertTranscription(any());
    }

    @Test
    void startTranscription_tooManyHotWordsReturnsA0403() {
        stubMeeting(visibleMeeting());
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("FEISHU_MINUTES");
        request.setMinutesToken("tok");
        request.setHotWords(java.util.Collections.nCopies(51, "热词"));
        assertBiz(() -> service.startTranscription("1001", request), "A0403");
    }

    @Test
    void startTranscription_hotWordTooLongReturnsA0403() {
        stubMeeting(visibleMeeting());
        StartTranscriptionRequest request = new StartTranscriptionRequest();
        request.setSource("FEISHU_MINUTES");
        request.setMinutesToken("tok");
        request.setHotWords(List.of("一".repeat(21)));
        assertBiz(() -> service.startTranscription("1001", request), "A0403");
    }

    // =====================================================================
    // 10.5 查询转写结果
    // =====================================================================

    @Test
    void transcript_noTranscriptionReturnsEmptyStructure() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(null);

        TranscriptVO vo = service.transcript("1001");

        assertThat(vo.getTranscriptionId()).isEmpty();
        assertThat(vo.getStatus()).isEmpty();
        assertThat(vo.getSegments()).isEmpty();
        assertThat(vo.getSpeakers()).isEmpty();
        assertThat(vo.getFailedReason().getErrorCode()).isNull();
    }

    @Test
    void transcript_pendingHidesSegments() {
        stubMeeting(visibleMeeting());
        MeetingTranscription latest = transcription(2001L, "PENDING", 10);
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(latest);

        TranscriptVO vo = service.transcript("1001");

        assertThat(vo.getTranscriptionId()).isEqualTo("2001");
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getProgress()).isEqualTo(10);
        assertThat(vo.getSegments()).isEmpty();
        assertThat(vo.getUpdatedAt()).isEqualTo("2026-12-23 07:30:00");
        verify(segmentMapper, never()).selectByTranscription(anyLong(), anyLong());
    }

    @Test
    void transcript_completedReturnsSpeakersAndSegments() {
        stubMeeting(visibleMeeting());
        MeetingTranscription latest = transcription(2001L, "COMPLETED", 100);
        latest.setSpeakers("[{\"speakerId\":\"spk_1\",\"speakerName\":\"张三\",\"role\":\"主持人\"}]");
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(latest);
        TranscriptSegment s1 = new TranscriptSegment();
        s1.setId(701L);
        s1.setTranscriptionId(2001L);
        s1.setSeq(1);
        s1.setStartMs(0L);
        s1.setEndMs(1500L);
        s1.setSpeakerId("spk_1");
        s1.setSpeakerName("张三");
        s1.setText("大家好，开始评审");
        s1.setConfidence(new BigDecimal("0.9500"));
        TranscriptSegment s2 = new TranscriptSegment();
        s2.setId(702L);
        s2.setTranscriptionId(2001L);
        s2.setSeq(2);
        s2.setStartMs(1500L);
        s2.setEndMs(3000L);
        s2.setSpeakerId("spk_1");
        s2.setSpeakerName("张三");
        s2.setText("第二段");
        when(segmentMapper.selectByTranscription(TENANT_ID, 2001L)).thenReturn(List.of(s1, s2));

        TranscriptVO vo = service.transcript("1001");

        assertThat(vo.getStatus()).isEqualTo("COMPLETED");
        assertThat(vo.getSpeakers()).hasSize(1);
        assertThat(vo.getSpeakers().get(0).getSpeakerId()).isEqualTo("spk_1");
        assertThat(vo.getSpeakers().get(0).getRole()).isEqualTo("主持人");
        assertThat(vo.getSegments()).hasSize(2);
        TranscriptSegmentVO first = vo.getSegments().get(0);
        assertThat(first.getSegmentId()).isEqualTo("701");
        assertThat(first.getSeq()).isEqualTo(1);
        assertThat(first.getStartMs()).isZero();
        assertThat(first.getEndMs()).isEqualTo(1500L);
        assertThat(first.getSpeakerName()).isEqualTo("张三");
        assertThat(first.getText()).isEqualTo("大家好，开始评审");
        assertThat(first.getConfidence()).isEqualTo("0.9500");
        assertThat(vo.getSegments().get(1).getConfidence()).isEmpty();
        assertThat(vo.getFailedReason().getErrorCode()).isNull();
    }

    @Test
    void transcript_failedParsesFailedReason() {
        stubMeeting(visibleMeeting());
        MeetingTranscription latest = transcription(2001L, "FAILED", 100);
        latest.setFailedReason("{\"errorCode\":\"C0301\",\"errorMessage\":\"asr failed\","
                + "\"userTip\":\"语音转写未完成，录音已保存\"}");
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(latest);

        TranscriptVO vo = service.transcript("1001");

        assertThat(vo.getStatus()).isEqualTo("FAILED");
        assertThat(vo.getSegments()).isEmpty();
        assertThat(vo.getFailedReason().getErrorCode()).isEqualTo("C0301");
        assertThat(vo.getFailedReason().getErrorMessage()).isEqualTo("asr failed");
        assertThat(vo.getFailedReason().getUserTip()).isEqualTo("语音转写未完成，录音已保存");
    }

    // =====================================================================
    // 10.6 校正发言人
    // =====================================================================

    private MeetingTranscription completedTranscriptionWithSpeakers() {
        MeetingTranscription latest = transcription(2001L, "COMPLETED", 100);
        latest.setSpeakers("[{\"speakerId\":\"spk_1\",\"speakerName\":\"发言人1\",\"role\":\"主持人\"},"
                + "{\"speakerId\":\"spk_2\",\"speakerName\":\"发言人2\",\"role\":\"\"}]");
        return latest;
    }

    @Test
    void updateSpeakers_renamesSpeakerAndCorrectsSegment() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(completedTranscriptionWithSpeakers());
        when(segmentMapper.selectInTranscription(TENANT_ID, 2001L, 701L)).thenReturn(new TranscriptSegment());
        when(segmentMapper.updateSpeakerNameBySpeakerId(TENANT_ID, 2001L, "spk_1", "张三")).thenReturn(3);
        when(segmentMapper.updateSpeakerNameBySegmentId(TENANT_ID, 2001L, 701L, "李四")).thenReturn(1);
        UpdateSpeakersRequest request = new UpdateSpeakersRequest();
        UpdateSpeakersRequest.SpeakerRename rename = new UpdateSpeakersRequest.SpeakerRename();
        rename.setSpeakerId("spk_1");
        rename.setSpeakerName("张三");
        UpdateSpeakersRequest.SegmentSpeaker correction = new UpdateSpeakersRequest.SegmentSpeaker();
        correction.setSegmentId("701");
        correction.setSpeakerName("李四");
        request.setSpeakers(List.of(rename));
        request.setSegments(List.of(correction));

        SpeakerCorrectionVO vo = service.updateSpeakers("1001", request);

        assertThat(vo.getUpdatedSegments()).isEqualTo(4);
        assertThat(vo.getSpeakers())
                .extracting(TranscriptSpeakerVO::getSpeakerId, TranscriptSpeakerVO::getSpeakerName,
                        TranscriptSpeakerVO::getRole)
                .containsExactly(tuple("spk_1", "张三", "主持人"), tuple("spk_2", "发言人2", ""));
        ArgumentCaptor<String> speakersJson = ArgumentCaptor.forClass(String.class);
        verify(transcriptionMapper).updateSpeakers(eq(2001L), eq(TENANT_ID), speakersJson.capture());
        assertThat(speakersJson.getValue()).contains("\"speakerName\":\"张三\"").contains("spk_2");
        verify(segmentMapper).updateSpeakerNameBySpeakerId(TENANT_ID, 2001L, "spk_1", "张三");
        verify(segmentMapper).updateSpeakerNameBySegmentId(TENANT_ID, 2001L, 701L, "李四");
        verify(auditPort).record(any(AuditPort.AuditEvent.class));
    }

    @Test
    void updateSpeakers_emptyRequestReturnsA0401() {
        stubMeeting(visibleMeeting());
        assertBiz(() -> service.updateSpeakers("1001", new UpdateSpeakersRequest()), "A0401");
        verify(transcriptionMapper, never()).selectLatest(anyLong(), anyLong());
    }

    @Test
    void updateSpeakers_transcriptionNotCompletedReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID))
                .thenReturn(transcription(2001L, "PENDING", 20));
        UpdateSpeakersRequest request = new UpdateSpeakersRequest();
        UpdateSpeakersRequest.SpeakerRename rename = new UpdateSpeakersRequest.SpeakerRename();
        rename.setSpeakerId("spk_1");
        rename.setSpeakerName("张三");
        request.setSpeakers(List.of(rename));
        assertBiz(() -> service.updateSpeakers("1001", request), "A0430",
                "会议转写尚未完成，请等待转写完成后再校对发言人");
    }

    @Test
    void updateSpeakers_unknownSpeakerIdReturnsA0402() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(completedTranscriptionWithSpeakers());
        UpdateSpeakersRequest request = new UpdateSpeakersRequest();
        UpdateSpeakersRequest.SpeakerRename rename = new UpdateSpeakersRequest.SpeakerRename();
        rename.setSpeakerId("spk_9");
        rename.setSpeakerName("张三");
        request.setSpeakers(List.of(rename));
        assertBiz(() -> service.updateSpeakers("1001", request), "A0402");
        verify(transcriptionMapper, never()).updateSpeakers(anyLong(), anyLong(), anyString());
    }

    @Test
    void updateSpeakers_unknownSegmentIdReturnsA0402() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(completedTranscriptionWithSpeakers());
        when(segmentMapper.selectInTranscription(TENANT_ID, 2001L, 798L)).thenReturn(null);
        UpdateSpeakersRequest request = new UpdateSpeakersRequest();
        UpdateSpeakersRequest.SegmentSpeaker correction = new UpdateSpeakersRequest.SegmentSpeaker();
        correction.setSegmentId("798");
        correction.setSpeakerName("李四");
        request.setSegments(List.of(correction));
        assertBiz(() -> service.updateSpeakers("1001", request), "A0402");
        verify(segmentMapper, never()).updateSpeakerNameBySegmentId(anyLong(), anyLong(), anyLong(), anyString());
    }

    // =====================================================================
    // 10.7 生成会议纪要
    // =====================================================================

    @Test
    void generateMinutes_firstTimeCreatesGeneratingMinuteAndTask() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID))
                .thenReturn(transcription(2001L, "COMPLETED", 100));
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(null);
        when(taskPort.createTask(any(TaskPort.CreateTaskCommand.class)))
                .thenReturn(new TaskPort.TaskCreated("9100", "CREATED"));
        GenerateMinutesRequest request = new GenerateMinutesRequest();
        request.setTemplateId("55");
        request.setInstruction("重点提炼待办");

        TaskAcceptedVO vo = service.generateMinutes("1001", request);

        assertThat(vo.getTaskId()).isEqualTo("9100");
        assertThat(vo.getStatus()).isEqualTo("CREATED");
        ArgumentCaptor<MeetingMinute> minuteCaptor = ArgumentCaptor.forClass(MeetingMinute.class);
        verify(minuteMapper).insertMinute(minuteCaptor.capture());
        MeetingMinute inserted = minuteCaptor.getValue();
        assertThat(inserted.getId()).isPositive();
        assertThat(inserted.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(inserted.getMeetingId()).isEqualTo(MEETING_ID);
        assertThat(inserted.getStatus()).isEqualTo("GENERATING");
        assertThat(inserted.getVersion()).isZero();
        assertThat(inserted.getTemplateId()).isEqualTo(55L);
        assertThat(inserted.getSummary()).isEmpty();
        assertThat(inserted.getKeyPoints()).isEqualTo("[]");
        assertThat(inserted.getResolutions()).isEqualTo("[]");
        assertThat(inserted.getActionItems()).isEqualTo("[]");
        verify(minuteMapper, never()).markGenerating(anyLong(), anyLong(), any());

        ArgumentCaptor<TaskPort.CreateTaskCommand> taskCaptor =
                ArgumentCaptor.forClass(TaskPort.CreateTaskCommand.class);
        verify(taskPort).createTask(taskCaptor.capture());
        TaskPort.CreateTaskCommand command = taskCaptor.getValue();
        assertThat(command.scene()).isEqualTo("MEETING_MINUTES");
        assertThat(command.title()).startsWith("生成会议纪要：产品评审会");
        assertThat(command.input())
                .containsEntry("operation", "GENERATE_MINUTES")
                .containsEntry("meetingId", "1001")
                .containsEntry("minutesId", String.valueOf(inserted.getId()))
                .containsEntry("transcriptionId", "2001")
                .containsEntry("templateId", "55")
                .containsEntry("instruction", "重点提炼待办");
        verify(meetingMapper).updateStatus(MEETING_ID, TENANT_ID, "MINUTES_GENERATING", "{}");
    }

    @Test
    void generateMinutes_regenerateExistingMinuteMarksGenerating() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID))
                .thenReturn(transcription(2001L, "COMPLETED", 100));
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID))
                .thenReturn(minute(MINUTE_ID, "DRAFT", 2, "旧摘要"));
        when(taskPort.createTask(any(TaskPort.CreateTaskCommand.class)))
                .thenReturn(new TaskPort.TaskCreated("9101", "CREATED"));

        TaskAcceptedVO vo = service.generateMinutes("1001", new GenerateMinutesRequest());

        assertThat(vo.getTaskId()).isEqualTo("9101");
        verify(minuteMapper).markGenerating(MINUTE_ID, TENANT_ID, 77L);
        verify(minuteMapper, never()).insertMinute(any());
        ArgumentCaptor<TaskPort.CreateTaskCommand> taskCaptor =
                ArgumentCaptor.forClass(TaskPort.CreateTaskCommand.class);
        verify(taskPort).createTask(taskCaptor.capture());
        assertThat(taskCaptor.getValue().input())
                .containsEntry("minutesId", "3001")
                .containsEntry("templateId", "77");
    }

    @Test
    void generateMinutes_transcriptionNotCompletedReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID))
                .thenReturn(transcription(2001L, "PROCESSING", 60));
        assertBiz(() -> service.generateMinutes("1001", new GenerateMinutesRequest()), "A0430",
                "会议转写尚未完成，请先完成转写再生成纪要");
        verify(taskPort, never()).createTask(any());
        verify(minuteMapper, never()).insertMinute(any());
    }

    @Test
    void generateMinutes_missingTranscriptionReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID)).thenReturn(null);
        assertBiz(() -> service.generateMinutes("1001", new GenerateMinutesRequest()), "A0430",
                "会议转写尚未完成，请先完成转写再生成纪要");
        verify(taskPort, never()).createTask(any());
    }

    @Test
    void generateMinutes_alreadyGeneratingReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(transcriptionMapper.selectLatest(TENANT_ID, MEETING_ID))
                .thenReturn(transcription(2001L, "COMPLETED", 100));
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID))
                .thenReturn(minute(MINUTE_ID, "GENERATING", 1, ""));
        assertBiz(() -> service.generateMinutes("1001", new GenerateMinutesRequest()), "A0430");
        verify(taskPort, never()).createTask(any());
        verify(minuteMapper, never()).markGenerating(anyLong(), anyLong(), any());
    }

    // =====================================================================
    // 10.8 查询当前纪要
    // =====================================================================

    @Test
    void minutes_notGeneratedReturnsNoneStructure() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(null);

        MinutesVO vo = service.minutes("1001");

        assertThat(vo.getMeetingId()).isEqualTo("1001");
        assertThat(vo.getStatus()).isEqualTo("NONE");
        assertThat(vo.getVersion()).isZero();
        assertThat(vo.getMinutesId()).isEmpty();
        assertThat(vo.getSummary()).isEmpty();
        assertThat(vo.getKeyPoints()).isEmpty();
        assertThat(vo.getResolutions()).isEmpty();
        assertThat(vo.getActionItems()).isEmpty();
        assertThat(vo.getConfirmedAt()).isEmpty();
        assertThat(vo.getLastGeneratedAt()).isEmpty();
    }

    @Test
    void minutes_returnsParsedStructuredContent() {
        stubMeeting(visibleMeeting());
        MeetingMinute stored = minute(MINUTE_ID, "CONFIRMED", 4, "本次评审确认了 V2 范围");
        stored.setKeyPoints("[\"V2 范围冻结\",\"12 月 30 日前联调\"]");
        stored.setResolutions("[{\"resolutionId\":\"r_1\",\"content\":\"供应商对账延期\","
                + "\"sourceSegmentId\":\"seg_18\",\"pendingConfirm\":false}]");
        stored.setActionItems("[{\"actionItemId\":\"ai_1\",\"title\":\"完成联调\",\"description\":\"与财务系统联调\","
                + "\"ownerId\":\"2001\",\"ownerName\":\"李四\",\"ownerPending\":false,"
                + "\"dueTime\":\"2026-12-30 10:00:00\",\"duePending\":false,\"priority\":\"HIGH\","
                + "\"sourceSegmentId\":\"seg_20\",\"confirmed\":true}]");
        stored.setConfirmedBy(2001L);
        stored.setConfirmedByName("李四");
        stored.setConfirmedAt(OffsetDateTime.of(2026, 12, 24, 2, 0, 0, 0, ZoneOffset.UTC));
        stored.setLastGeneratedAt(OffsetDateTime.of(2026, 12, 23, 7, 40, 12, 0, ZoneOffset.UTC));
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(stored);

        MinutesVO vo = service.minutes("1001");

        assertThat(vo.getMinutesId()).isEqualTo("3001");
        assertThat(vo.getMeetingId()).isEqualTo("1001");
        assertThat(vo.getStatus()).isEqualTo("CONFIRMED");
        assertThat(vo.getVersion()).isEqualTo(4);
        assertThat(vo.getTemplateId()).isEqualTo("77");
        assertThat(vo.getSummary()).isEqualTo("本次评审确认了 V2 范围");
        assertThat(vo.getKeyPoints()).containsExactly("V2 范围冻结", "12 月 30 日前联调");
        assertThat(vo.getResolutions()).singleElement().satisfies(resolution -> {
            assertThat(resolution.getResolutionId()).isEqualTo("r_1");
            assertThat(resolution.getContent()).isEqualTo("供应商对账延期");
            assertThat(resolution.getSourceSegmentId()).isEqualTo("seg_18");
            assertThat(resolution.getPendingConfirm()).isFalse();
        });
        assertThat(vo.getActionItems()).singleElement().satisfies(item -> {
            assertThat(item.getActionItemId()).isEqualTo("ai_1");
            assertThat(item.getTitle()).isEqualTo("完成联调");
            assertThat(item.getOwnerId()).isEqualTo("2001");
            assertThat(item.getOwnerName()).isEqualTo("李四");
            assertThat(item.getOwnerPending()).isFalse();
            assertThat(item.getDueTime()).isEqualTo("2026-12-30 10:00:00");
            assertThat(item.getDuePending()).isFalse();
            assertThat(item.getPriority()).isEqualTo("HIGH");
            assertThat(item.getConfirmed()).isTrue();
        });
        assertThat(vo.getConfirmedBy()).isEqualTo("2001");
        assertThat(vo.getConfirmedByName()).isEqualTo("李四");
        assertThat(vo.getConfirmedAt()).isEqualTo("2026-12-24 02:00:00");
        assertThat(vo.getLastGeneratedAt()).isEqualTo("2026-12-23 07:40:12");
        assertThat(vo.getCreatedAt()).isEqualTo("2026-12-23 07:40:12");
        assertThat(vo.getUpdatedAt()).isEqualTo("2026-12-23 07:41:03");
    }

    // =====================================================================
    // 10.9 编辑纪要
    // =====================================================================

    @Test
    void updateMinutes_normalizesContentConfirmsValidatedItemsAndWritesManualVersion() throws Exception {
        stubMeeting(visibleMeeting());
        MeetingMinute existing = minute(MINUTE_ID, "CONFIRMED", 1, "旧摘要");
        existing.setConfirmedBy(OTHER_USER_ID);
        existing.setConfirmedByName("李四");
        existing.setConfirmedAt(OffsetDateTime.of(2026, 12, 24, 1, 0, 0, 0, ZoneOffset.UTC));
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(existing).thenReturn(null);
        when(userDirectoryPort.findById(TENANT, "2001")).thenReturn(Optional.of(userInfo("2001", "李四", "lisi@example.com")));
        when(minuteMapper.updateWithVersion(anyLong(), anyLong(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyInt())).thenReturn(1);

        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(1);
        request.setSummary("新摘要");
        request.setKeyPoints(null);
        MinuteResolutionVO resolution = new MinuteResolutionVO();
        resolution.setContent(" 供应商对账延期 ");
        request.setResolutions(List.of(resolution));
        MinuteActionItemVO first = new MinuteActionItemVO();
        first.setTitle(" 完成联调 ");
        first.setOwnerId("2001");
        first.setDueTime("2026-12-30 10:00:00");
        first.setPriority("high");
        first.setConfirmed(true);
        MinuteActionItemVO second = new MinuteActionItemVO();
        second.setTitle("补充模板");
        second.setOwnerPending(true);
        second.setDuePending(true);
        request.setActionItems(List.of(first, second));

        MinutesVO vo = service.updateMinutes("1001", request);

        ArgumentCaptor<String> summaryArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> keyPointsArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> resolutionsArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> actionItemsArg = ArgumentCaptor.forClass(String.class);
        verify(minuteMapper).updateWithVersion(eq(MINUTE_ID), eq(TENANT_ID), summaryArg.capture(),
                keyPointsArg.capture(), resolutionsArg.capture(), actionItemsArg.capture(),
                eq("DRAFT"), isNull(), eq(""), isNull(), eq(1));
        assertThat(summaryArg.getValue()).isEqualTo("新摘要");
        assertThat(keyPointsArg.getValue()).isEqualTo("[]");
        assertThat(readResolutions(resolutionsArg.getValue())).singleElement().satisfies(r -> {
            assertThat(r.getResolutionId()).isEqualTo("r_1");
            assertThat(r.getContent()).isEqualTo("供应商对账延期");
            assertThat(r.getSourceSegmentId()).isEmpty();
            assertThat(r.getPendingConfirm()).isFalse();
        });
        List<MinuteActionItemVO> savedActions = readActionItems(actionItemsArg.getValue());
        assertThat(savedActions).hasSize(2);
        assertThat(savedActions.get(0).getActionItemId()).isEqualTo("ai_1");
        assertThat(savedActions.get(0).getTitle()).isEqualTo("完成联调");
        assertThat(savedActions.get(0).getOwnerId()).isEqualTo("2001");
        assertThat(savedActions.get(0).getOwnerName()).isEqualTo("李四");
        assertThat(savedActions.get(0).getDueTime()).isEqualTo("2026-12-30 10:00:00");
        assertThat(savedActions.get(0).getPriority()).isEqualTo("HIGH");
        assertThat(savedActions.get(0).getConfirmed()).isTrue();
        assertThat(savedActions.get(1).getActionItemId()).isEqualTo("ai_2");
        assertThat(savedActions.get(1).getOwnerId()).isEmpty();
        assertThat(savedActions.get(1).getOwnerName()).isEmpty();
        assertThat(savedActions.get(1).getOwnerPending()).isTrue();
        assertThat(savedActions.get(1).getDuePending()).isTrue();
        assertThat(savedActions.get(1).getConfirmed()).isFalse();

        ArgumentCaptor<MeetingMinuteVersion> versionCaptor = ArgumentCaptor.forClass(MeetingMinuteVersion.class);
        verify(minuteVersionMapper).insertVersion(versionCaptor.capture());
        MeetingMinuteVersion version = versionCaptor.getValue();
        assertThat(version.getId()).isPositive();
        assertThat(version.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(version.getMinuteId()).isEqualTo(MINUTE_ID);
        assertThat(version.getMeetingId()).isEqualTo(MEETING_ID);
        assertThat(version.getVersion()).isEqualTo(2);
        assertThat(version.getSummary()).isEqualTo("新摘要");
        assertThat(version.getKeyPoints()).isEqualTo("[]");
        assertThat(version.getChangeType()).isEqualTo("MANUAL_EDIT");
        assertThat(version.getCreatedBy()).isEqualTo(USER_ID);
        assertThat(version.getCreatedByName()).isEqualTo("张三");

        assertThat(vo.getVersion()).isEqualTo(2);
        assertThat(vo.getStatus()).isEqualTo("DRAFT");
        assertThat(vo.getSummary()).isEqualTo("新摘要");
        assertThat(vo.getKeyPoints()).isEmpty();
        assertThat(vo.getResolutions()).singleElement()
                .satisfies(r -> assertThat(r.getResolutionId()).isEqualTo("r_1"));
        assertThat(vo.getActionItems()).hasSize(2);
        assertThat(vo.getActionItems().get(0).getOwnerName()).isEqualTo("李四");
        assertThat(vo.getActionItems().get(0).getPriority()).isEqualTo("HIGH");
        assertThat(vo.getActionItems().get(1).getOwnerPending()).isTrue();
        assertThat(vo.getConfirmedBy()).isEmpty();
        assertThat(vo.getConfirmedByName()).isEmpty();
        assertThat(vo.getConfirmedAt()).isEmpty();
        verify(auditPort).record(any(AuditPort.AuditEvent.class));
    }

    @Test
    void updateMinutes_keepsUnsetFieldsAndClearsExplicitNull() throws Exception {
        stubMeeting(visibleMeeting());
        MeetingMinute existing = minute(MINUTE_ID, "DRAFT", 2, "旧摘要");
        existing.setKeyPoints("[\"k1\"]");
        existing.setResolutions("[{\"resolutionId\":\"r_9\",\"content\":\"旧决议\",\"sourceSegmentId\":\"\",\"pendingConfirm\":false}]");
        existing.setActionItems("[{\"actionItemId\":\"ai_9\",\"title\":\"旧待办\",\"description\":\"\",\"ownerId\":\"\","
                + "\"ownerName\":\"\",\"ownerPending\":true,\"dueTime\":\"\",\"duePending\":true,"
                + "\"priority\":\"MEDIUM\",\"sourceSegmentId\":\"\",\"confirmed\":false}]");
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(existing).thenReturn(null);
        when(minuteMapper.updateWithVersion(anyLong(), anyLong(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyInt())).thenReturn(1);

        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(2);
        request.setSummary(null);
        request.setResolutions(null);

        MinutesVO vo = service.updateMinutes("1001", request);

        ArgumentCaptor<String> summaryArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> keyPointsArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> resolutionsArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> actionItemsArg = ArgumentCaptor.forClass(String.class);
        verify(minuteMapper).updateWithVersion(eq(MINUTE_ID), eq(TENANT_ID), summaryArg.capture(),
                keyPointsArg.capture(), resolutionsArg.capture(), actionItemsArg.capture(),
                eq("DRAFT"), isNull(), eq(""), isNull(), eq(2));
        assertThat(summaryArg.getValue()).isEmpty();
        assertThat(keyPointsArg.getValue()).contains("k1");
        assertThat(resolutionsArg.getValue()).isEqualTo("[]");
        assertThat(readActionItems(actionItemsArg.getValue())).singleElement()
                .satisfies(item -> assertThat(item.getTitle()).isEqualTo("旧待办"));

        ArgumentCaptor<MeetingMinuteVersion> versionCaptor = ArgumentCaptor.forClass(MeetingMinuteVersion.class);
        verify(minuteVersionMapper).insertVersion(versionCaptor.capture());
        assertThat(versionCaptor.getValue().getVersion()).isEqualTo(3);

        assertThat(vo.getVersion()).isEqualTo(3);
        assertThat(vo.getSummary()).isEmpty();
        assertThat(vo.getKeyPoints()).containsExactly("k1");
        assertThat(vo.getResolutions()).isEmpty();
        assertThat(vo.getActionItems()).hasSize(1);
        assertThat(vo.getActionItems().get(0).getTitle()).isEqualTo("旧待办");
    }

    @Test
    void updateMinutes_versionMismatchReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "DRAFT", 2, "摘要"));
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(1);
        request.setSummary("x");
        assertBiz(() -> service.updateMinutes("1001", request), "A0430");
        verify(minuteMapper, never()).updateWithVersion(anyLong(), anyLong(), any(), any(), any(), any(), any(), any(),
                any(), any(), anyInt());
        verify(minuteVersionMapper, never()).insertVersion(any());
    }

    @Test
    void updateMinutes_optimisticLockFailureReturnsA0430WithoutVersionRecord() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "DRAFT", 1, "摘要"));
        when(minuteMapper.updateWithVersion(anyLong(), anyLong(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyInt())).thenReturn(0);
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(1);
        request.setSummary("x");
        assertBiz(() -> service.updateMinutes("1001", request), "A0430");
        verify(minuteVersionMapper, never()).insertVersion(any());
    }

    @Test
    void updateMinutes_confirmWithPendingOwnerOrDueReturnsA0402() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "DRAFT", 1, "摘要"));
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(1);
        MinuteActionItemVO item = new MinuteActionItemVO();
        item.setTitle("待办");
        item.setOwnerPending(true);
        item.setConfirmed(true);
        request.setActionItems(List.of(item));
        assertBiz(() -> service.updateMinutes("1001", request), "A0402");
        verify(minuteMapper, never()).updateWithVersion(anyLong(), anyLong(), any(), any(), any(), any(), any(), any(),
                any(), any(), anyInt());
    }

    @Test
    void updateMinutes_unknownOwnerReturnsA0402() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "DRAFT", 1, "摘要"));
        when(userDirectoryPort.findById(TENANT, "9999")).thenReturn(Optional.empty());
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(1);
        MinuteActionItemVO item = new MinuteActionItemVO();
        item.setTitle("待办");
        item.setOwnerId("9999");
        request.setActionItems(List.of(item));
        assertBiz(() -> service.updateMinutes("1001", request), "A0402");
    }

    @Test
    void updateMinutes_invalidDueTimeReturnsA0402() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "DRAFT", 1, "摘要"));
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(1);
        MinuteActionItemVO item = new MinuteActionItemVO();
        item.setTitle("待办");
        item.setDueTime("2026/12/30 10:00");
        request.setActionItems(List.of(item));
        assertBiz(() -> service.updateMinutes("1001", request), "A0402");
    }

    @Test
    void updateMinutes_invalidPriorityReturnsA0402() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "DRAFT", 1, "摘要"));
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(1);
        MinuteActionItemVO item = new MinuteActionItemVO();
        item.setTitle("待办");
        item.setPriority("CRITICAL");
        request.setActionItems(List.of(item));
        assertBiz(() -> service.updateMinutes("1001", request), "A0402");
    }

    @Test
    void updateMinutes_duplicateActionItemIdReturnsA0402() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "DRAFT", 1, "摘要"));
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(1);
        MinuteActionItemVO first = new MinuteActionItemVO();
        first.setActionItemId("ai_1");
        first.setTitle("待办一");
        MinuteActionItemVO second = new MinuteActionItemVO();
        second.setActionItemId("ai_1");
        second.setTitle("待办二");
        request.setActionItems(List.of(first, second));
        assertBiz(() -> service.updateMinutes("1001", request), "A0402");
    }

    @Test
    void updateMinutes_minutesNotGeneratedCreatesManualDraftWhenVersionZero() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(null);
        when(minuteMapper.updateWithVersion(anyLong(), eq(TENANT_ID), any(), any(), any(), any(),
                eq("DRAFT"), isNull(), eq(""), isNull(), eq(0))).thenReturn(1);
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(0);
        request.setSummary("人工填写的摘要");
        request.setKeyPoints(List.of("要点一"));

        MinutesVO vo = service.updateMinutes("1001", request);

        ArgumentCaptor<MeetingMinute> inserted = ArgumentCaptor.forClass(MeetingMinute.class);
        verify(minuteMapper).insertMinute(inserted.capture());
        assertThat(inserted.getValue().getStatus()).isEqualTo("DRAFT");
        assertThat(inserted.getValue().getMeetingId()).isEqualTo(MEETING_ID);
        verify(minuteMapper).updateWithVersion(eq(inserted.getValue().getId()), eq(TENANT_ID),
                eq("人工填写的摘要"), eq("[\"要点一\"]"), eq("[]"), eq("[]"),
                eq("DRAFT"), isNull(), eq(""), isNull(), eq(0));
        verify(minuteVersionMapper).insertVersion(any(MeetingMinuteVersion.class));
        assertThat(vo.getVersion()).isEqualTo(1);
        assertThat(vo.getSummary()).isEqualTo("人工填写的摘要");
    }

    @Test
    void updateMinutes_minutesNotGeneratedRejectsNonZeroVersion() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(null);
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(1);
        request.setSummary("x");
        assertBiz(() -> service.updateMinutes("1001", request), "A0430");
    }

    @Test
    void updateMinutes_whileGeneratingReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(minute(MINUTE_ID, "GENERATING", 0, ""));
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setVersion(0);
        request.setSummary("x");
        assertBiz(() -> service.updateMinutes("1001", request), "A0430");
    }

    @Test
    void updateMinutes_missingVersionReturnsA0401() {
        stubMeeting(visibleMeeting());
        UpdateMinutesRequest request = new UpdateMinutesRequest();
        request.setSummary("x");
        assertBiz(() -> service.updateMinutes("1001", request), "A0401");
    }

    // =====================================================================
    // 10.10 纪要版本记录
    // =====================================================================

    @Test
    void minuteVersions_paginatesAndMapsVersions() {
        stubMeeting(visibleMeeting());
        when(minuteVersionMapper.countByMeeting(TENANT_ID, MEETING_ID)).thenReturn(25L);
        MeetingMinuteVersion v2 = new MeetingMinuteVersion();
        v2.setId(4002L);
        v2.setTenantId(TENANT_ID);
        v2.setMinuteId(MINUTE_ID);
        v2.setMeetingId(MEETING_ID);
        v2.setVersion(2);
        v2.setSummary("摘要2");
        v2.setChangeType("MANUAL_EDIT");
        v2.setCreatedBy(USER_ID);
        v2.setCreatedByName("张三");
        v2.setCreatedAt(OffsetDateTime.of(2026, 12, 23, 8, 0, 0, 0, ZoneOffset.UTC));
        when(minuteVersionMapper.selectPage(TENANT_ID, MEETING_ID, true, 20, 20L)).thenReturn(List.of(v2));
        PageQuery query = PageQuery.of(2, 20);
        query.setSortBy("version");
        query.setSortOrder("ASC");

        PageResult<MinutesVersionVO> result = service.minuteVersions("1001", query);

        assertThat(result.getTotal()).isEqualTo(25);
        assertThat(result.getPageNum()).isEqualTo(2);
        assertThat(result.getPageSize()).isEqualTo(20);
        assertThat(result.getPages()).isEqualTo(2);
        assertThat(result.getList()).singleElement().satisfies(vo -> {
            assertThat(vo.getVersion()).isEqualTo(2);
            assertThat(vo.getSummary()).isEqualTo("摘要2");
            assertThat(vo.getChangeType()).isEqualTo("MANUAL_EDIT");
            assertThat(vo.getCreatedBy()).isEqualTo(USER);
            assertThat(vo.getCreatedByName()).isEqualTo("张三");
            assertThat(vo.getCreatedAt()).isEqualTo("2026-12-23 08:00:00");
        });
    }

    @Test
    void minuteVersions_zeroTotalReturnsEmptyPage() {
        stubMeeting(visibleMeeting());
        when(minuteVersionMapper.countByMeeting(TENANT_ID, MEETING_ID)).thenReturn(0L);
        PageResult<MinutesVersionVO> result = service.minuteVersions("1001", PageQuery.of(1, 20));
        assertThat(result.getTotal()).isZero();
        assertThat(result.getList()).isEmpty();
        verify(minuteVersionMapper, never()).selectPage(anyLong(), anyLong(), anyBoolean(), anyInt(), anyLong());
    }

    @Test
    void minuteVersions_unsupportedSortFieldReturnsA0402() {
        stubMeeting(visibleMeeting());
        PageQuery query = PageQuery.of(1, 20);
        query.setSortBy("createdAt");
        assertBiz(() -> service.minuteVersions("1001", query), "A0402");
        verify(minuteVersionMapper, never()).countByMeeting(anyLong(), anyLong());
    }

    // =====================================================================
    // 10.11 分发纪要
    // =====================================================================

    private MeetingMinute distributableMinute() {
        MeetingMinute minute = minute(MINUTE_ID, "DRAFT", 3, "本次评审确认了 V2 范围");
        minute.setKeyPoints("[\"V2 范围冻结\"]");
        minute.setActionItems("[{\"actionItemId\":\"ai_1\",\"title\":\"完成联调\",\"description\":\"\","
                + "\"ownerId\":\"\",\"ownerName\":\"\",\"ownerPending\":true,\"dueTime\":\"\","
                + "\"duePending\":true,\"priority\":\"MEDIUM\",\"sourceSegmentId\":\"\",\"confirmed\":false}]");
        return minute;
    }

    private ConfirmationPort.CreateConfirmationCommand captureConfirmationCommand() {
        ArgumentCaptor<ConfirmationPort.CreateConfirmationCommand> captor =
                ArgumentCaptor.forClass(ConfirmationPort.CreateConfirmationCommand.class);
        verify(confirmationPort).create(captor.capture());
        return captor.getValue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void distribute_createsMinutesDistributeConfirmationWithPayload() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(distributableMinute());
        when(userDirectoryPort.findByIds(eq(TENANT), anyCollection()))
                .thenReturn(List.of(userInfo("2001", "李四", "lisi@example.com")));
        OffsetDateTime expiresAt = OffsetDateTime.of(2026, 12, 25, 7, 45, 0, 0, ZoneOffset.UTC);
        when(confirmationPort.create(any(ConfirmationPort.CreateConfirmationCommand.class)))
                .thenReturn(new ConfirmationPort.CreatedConfirmation("8801", "PENDING", expiresAt));
        DistributeMinutesRequest request = new DistributeMinutesRequest();
        request.setMinutesVersion(3);
        request.setRecipientUserIds(List.of("2001"));
        request.setRecipientChatIds(List.of("oc_123"));
        request.setChannels(List.of("FEISHU_IM"));
        request.setMessage("请查收");

        ConfirmationRefVO vo = service.distribute("1001", request);

        assertThat(vo.getConfirmationId()).isEqualTo("8801");
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getExpiresAt()).isEqualTo("2026-12-25 07:45:00");

        ConfirmationPort.CreateConfirmationCommand command = captureConfirmationCommand();
        assertThat(command.tenantId()).isEqualTo(TENANT);
        assertThat(command.requestedBy()).isEqualTo(USER);
        assertThat(command.confirmationType()).isEqualTo(ConfirmationConfirmationType.MINUTES_DISTRIBUTE);
        assertThat(command.riskLevel()).isEqualTo(ConfirmationRiskLevel.MEDIUM);
        assertThat(command.title()).isEqualTo("分发会议纪要：产品评审会");
        assertThat(command.summary()).contains("产品评审会").contains("v3");
        assertThat(command.editableFields())
                .containsExactlyInAnyOrder("message", "recipientUserIds", "recipientChatIds", "actionItems");
        assertThat(command.expiresAt())
                .isAfter(OffsetDateTime.now(ZoneOffset.UTC).plusHours(23))
                .isBefore(OffsetDateTime.now(ZoneOffset.UTC).plusHours(25));
        assertThat(command.taskId()).isNull();
        assertThat(command.stepId()).isNull();

        Map<String, Object> payload = command.payload();
        assertThat(payload)
                .containsEntry("meetingId", "1001")
                .containsEntry("meetingTitle", "产品评审会")
                .containsEntry("minutesId", "3001")
                .containsEntry("minutesVersion", 3)
                .containsEntry("summary", "本次评审确认了 V2 范围")
                .containsEntry("recipientUserIds", List.of("2001"))
                .containsEntry("recipientChatIds", List.of("oc_123"))
                .containsEntry("channels", List.of("FEISHU_IM"))
                .containsEntry("createWorkItems", true)
                .containsEntry("syncFeishuTasks", false)
                .containsEntry("message", "请查收");
        assertThat(payload.get("keyPoints")).isEqualTo(List.of("V2 范围冻结"));
        assertThat((List<?>) payload.get("actionItems")).hasSize(1);
        List<Map<String, Object>> recipients = (List<Map<String, Object>>) payload.get("recipients");
        assertThat(recipients).hasSize(2);
        assertThat(recipients.get(0))
                .containsEntry("recipientType", "USER")
                .containsEntry("userId", "2001")
                .containsEntry("name", "李四")
                .containsEntry("email", "lisi@example.com");
        assertThat(recipients.get(1))
                .containsEntry("recipientType", "CHAT")
                .containsEntry("chatId", "oc_123");
        verify(auditPort).record(any(AuditPort.AuditEvent.class));
    }

    @Test
    void distribute_explicitFlagsAndChatOnlyRecipient() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(distributableMinute());
        when(confirmationPort.create(any(ConfirmationPort.CreateConfirmationCommand.class)))
                .thenReturn(new ConfirmationPort.CreatedConfirmation("8802", "PENDING",
                        OffsetDateTime.of(2026, 12, 25, 7, 45, 0, 0, ZoneOffset.UTC)));
        DistributeMinutesRequest request = new DistributeMinutesRequest();
        request.setMinutesVersion(3);
        request.setRecipientChatIds(List.of("oc_1"));
        request.setChannels(List.of("FEISHU_IM", "FEISHU_IM"));
        request.setCreateWorkItems(false);
        request.setSyncFeishuTasks(true);

        ConfirmationRefVO vo = service.distribute("1001", request);

        assertThat(vo.getConfirmationId()).isEqualTo("8802");
        ConfirmationPort.CreateConfirmationCommand command = captureConfirmationCommand();
        assertThat(command.payload())
                .containsEntry("createWorkItems", false)
                .containsEntry("syncFeishuTasks", true)
                .containsEntry("recipientUserIds", List.of())
                .containsEntry("channels", List.of("FEISHU_IM"));
        verify(userDirectoryPort, never()).findByIds(any(), anyCollection());
    }

    @Test
    void distribute_unsupportedChannelReturnsA0403() {
        stubMeeting(visibleMeeting());
        DistributeMinutesRequest request = new DistributeMinutesRequest();
        request.setMinutesVersion(3);
        request.setRecipientUserIds(List.of("2001"));
        request.setChannels(List.of("EMAIL"));
        assertBiz(() -> service.distribute("1001", request), "A0403");
        verify(confirmationPort, never()).create(any());
    }

    @Test
    void distribute_noRecipientsReturnsA0401() {
        stubMeeting(visibleMeeting());
        DistributeMinutesRequest request = new DistributeMinutesRequest();
        request.setMinutesVersion(3);
        request.setChannels(List.of("FEISHU_IM"));
        assertBiz(() -> service.distribute("1001", request), "A0401");
        verify(confirmationPort, never()).create(any());
    }

    @Test
    void distribute_minutesVersionMismatchReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(distributableMinute());
        DistributeMinutesRequest request = new DistributeMinutesRequest();
        request.setMinutesVersion(2);
        request.setRecipientChatIds(List.of("oc_1"));
        request.setChannels(List.of("FEISHU_IM"));
        assertBiz(() -> service.distribute("1001", request), "A0430");
        verify(confirmationPort, never()).create(any());
    }

    @Test
    void distribute_minutesGeneratingReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID))
                .thenReturn(minute(MINUTE_ID, "GENERATING", 0, ""));
        DistributeMinutesRequest request = new DistributeMinutesRequest();
        request.setMinutesVersion(0);
        request.setRecipientChatIds(List.of("oc_1"));
        request.setChannels(List.of("FEISHU_IM"));
        assertBiz(() -> service.distribute("1001", request), "A0430");
        verify(confirmationPort, never()).create(any());
    }

    @Test
    void distribute_minutesNotGeneratedReturnsA0430() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(null);
        DistributeMinutesRequest request = new DistributeMinutesRequest();
        request.setMinutesVersion(1);
        request.setRecipientChatIds(List.of("oc_1"));
        request.setChannels(List.of("FEISHU_IM"));
        assertBiz(() -> service.distribute("1001", request), "A0430");
        verify(confirmationPort, never()).create(any());
    }

    @Test
    void distribute_unknownRecipientUserReturnsA0402() {
        stubMeeting(visibleMeeting());
        when(minuteMapper.selectByMeeting(TENANT_ID, MEETING_ID)).thenReturn(distributableMinute());
        when(userDirectoryPort.findByIds(eq(TENANT), anyCollection())).thenReturn(List.of());
        DistributeMinutesRequest request = new DistributeMinutesRequest();
        request.setMinutesVersion(3);
        request.setRecipientUserIds(List.of("9999"));
        request.setChannels(List.of("FEISHU_IM"));
        assertBiz(() -> service.distribute("1001", request), "A0402");
        verify(confirmationPort, never()).create(any());
    }

    // =====================================================================
    // JSON 读取辅助
    // =====================================================================

    private List<ParticipantVO> readParticipants(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<List<ParticipantVO>>() {
            });
        } catch (Exception e) {
            throw new AssertionError("invalid participants json: " + json, e);
        }
    }

    private List<MinuteResolutionVO> readResolutions(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<List<MinuteResolutionVO>>() {
            });
        } catch (Exception e) {
            throw new AssertionError("invalid resolutions json: " + json, e);
        }
    }

    private List<MinuteActionItemVO> readActionItems(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<List<MinuteActionItemVO>>() {
            });
        } catch (Exception e) {
            throw new AssertionError("invalid actionItems json: " + json, e);
        }
    }
}
