package com.yushou.api.modules.meeting.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.service.DataScopeService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.AuditPort;
import com.yushou.api.confirmation.dto.DecisionRequest;
import com.yushou.api.confirmation.service.ConfirmationService;
import com.yushou.api.modules.common.port.ConfirmationPort;
import com.yushou.api.modules.common.port.FileServicePort;
import com.yushou.api.modules.common.port.TaskPort;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.support.AuditOutcome;
import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.common.vo.FailedReasonVO;
import com.yushou.api.modules.common.vo.TaskAcceptedVO;
import com.yushou.api.modules.common.vo.TranscriptionAcceptedVO;
import com.yushou.api.modules.meeting.dto.CreateMeetingRequest;
import com.yushou.api.modules.meeting.dto.DistributeMinutesRequest;
import com.yushou.api.modules.meeting.dto.GenerateMinutesRequest;
import com.yushou.api.modules.meeting.dto.MeetingListQuery;
import com.yushou.api.modules.meeting.dto.StartTranscriptionRequest;
import com.yushou.api.modules.meeting.dto.UpdateMinutesRequest;
import com.yushou.api.modules.meeting.dto.UpdateSpeakersRequest;
import com.yushou.api.modules.meeting.service.MeetingService;
import com.yushou.api.modules.meeting.vo.MeetingVO;
import com.yushou.api.modules.meeting.vo.MinuteActionItemVO;
import com.yushou.api.modules.meeting.vo.MinuteResolutionVO;
import com.yushou.api.modules.meeting.vo.MinutesBriefVO;
import com.yushou.api.modules.meeting.vo.MinutesVO;
import com.yushou.api.modules.meeting.vo.MinutesVersionVO;
import com.yushou.api.modules.meeting.vo.ParticipantVO;
import com.yushou.api.modules.meeting.vo.SpeakerCorrectionVO;
import com.yushou.api.modules.meeting.vo.TranscriptSegmentVO;
import com.yushou.api.modules.meeting.vo.TranscriptSpeakerVO;
import com.yushou.api.modules.meeting.vo.TranscriptVO;
import com.yushou.api.modules.meeting.vo.TranscriptionBriefVO;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import com.yushou.common.api.ErrorCode;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 第十章 会议纪要（10.1~10.11）真实实现。
 *
 * <p>数据表：meeting / meeting_transcription / transcript_segment / meeting_minute / meeting_minute_version；
 * 外部依赖一律走端口：TaskPort（10.4/10.7 异步任务）、ConfirmationPort（10.11 确认单）、
 * FileServicePort（10.4 录音文件校验）、UserDirectoryPort（参会人/责任人/收件人校验）、AuditPort（写操作审计）。</p>
 *
 * <p>权限口径：先按租户取会议，非创建者/主持人/参会人返回 A0302；会议不存在返回 A0420；
 * 租户一律取 JWT（AuthContext），不信任请求参数。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MeetingServiceImpl implements MeetingService {

    /** 10.2 允许的排序字段（与 Controller 白名单一致） */
    private static final Set<String> MEETING_SORT_FIELDS = PageQuery.allow("startTime", "createdAt");
    /** 10.10 允许的排序字段 */
    private static final Set<String> MINUTE_VERSION_SORT_FIELDS = PageQuery.allow("version");
    /** 10.9 待办优先级取值 */
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");
    /** 10.11 确认单 MODIFY 决策允许修改的顶层字段（与接口文档 10.11 一致） */
    private static final Set<String> DISTRIBUTE_EDITABLE_FIELDS =
            Set.of("message", "actionItems");
    /** 10.4 录音文件大小上限：200MB */
    private static final long MAX_AUDIO_BYTES = 200L * 1024 * 1024;
    /** 接口时间格式：GMT yyyy-MM-dd HH:mm:ss */
    private static final DateTimeFormatter GMT_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MeetingMapper meetingMapper;
    private final MeetingTranscriptionMapper transcriptionMapper;
    private final TranscriptSegmentMapper segmentMapper;
    private final MeetingMinuteMapper minuteMapper;
    private final MeetingMinuteVersionMapper minuteVersionMapper;
    private final TaskPort taskPort;
    private final ConfirmationPort confirmationPort;
    private final ConfirmationService confirmationService;
    private final FileServicePort fileServicePort;
    private final UserDirectoryPort userDirectoryPort;
    private final AuditPort auditPort;
    private final DataScopeService dataScopeService;
    private final ObjectMapper objectMapper;

    // =====================================================================
    // 10.1 创建会议
    // =====================================================================

    @Override
    @Transactional
    public MeetingVO create(CreateMeetingRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (!StringUtils.hasText(request.getTitle())) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "title is required");
        }
        if (request.getStartTime() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "startTime is required");
        }
        if (request.getEndTime() != null && !request.getEndTime().isAfter(request.getStartTime())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "endTime must be later than startTime");
        }
        Long templateId = parseOptionalId(request.getTemplateId(), "templateId");
        Long relatedScheduleId = parseOptionalId(request.getRelatedScheduleId(), "relatedScheduleId");

        List<ParticipantVO> participants = buildParticipants(tenantIdText, request);
        String hostName = resolveUserName(principal, tenantIdText);

        Meeting meeting = new Meeting();
        meeting.setId(SnowflakeIdGenerator.nextId());
        meeting.setTenantId(tenantId);
        meeting.setCreatorId(userId);
        meeting.setTitle(request.getTitle().trim());
        meeting.setStartTime(toUtc(request.getStartTime()));
        meeting.setEndTime(toUtc(request.getEndTime()));
        meeting.setLocation(nullToEmpty(request.getLocation()));
        meeting.setAgenda(nullToEmpty(request.getAgenda()));
        meeting.setParticipants(writeJson(participants));
        meeting.setParticipantCount(participants.size());
        meeting.setHostId(userId);
        meeting.setHostName(truncate(hostName, 64));
        meeting.setTemplateId(templateId);
        meeting.setRelatedScheduleId(relatedScheduleId);
        meeting.setCalendarEventId("");
        meeting.setStatus("CREATED");
        meeting.setFailedReason("{}");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        meeting.setCreatedAt(now);
        meeting.setUpdatedAt(now);

        meetingMapper.insert(meeting);

        audit(principal, "meeting.create", String.valueOf(meeting.getId()),
                AuditOutcome.success("participantCount=" + participants.size()));
        return toMeetingVO(meeting, true, null, null);
    }

    // =====================================================================
    // 10.2 会议列表
    // =====================================================================

    @Override
    public PageResult<MeetingVO> list(MeetingListQuery query) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        MeetingListQuery q = query == null ? new MeetingListQuery() : query;
        int pageSize = q.resolvedPageSize();
        boolean asc = q.isAsc();
        String sortBy = q.requireAllowedSortBy(MEETING_SORT_FIELDS);
        String status = StringUtils.hasText(q.getStatus()) ? q.getStatus().trim() : null;
        String keywordPattern = likePattern(q.getKeyword());
        OffsetDateTime startFrom = toUtc(q.getStartTimeFrom());
        OffsetDateTime startTo = toUtc(q.getStartTimeTo());

        boolean allScope = dataScopeService.isAllScope(principal);
        MeetingListCondition condition = new MeetingListCondition(tenantId, userId, principal.userId(),
                allScope, keywordPattern, status, startFrom, startTo, sortBy, asc, 0, 0L);
        long total = meetingMapper.countVisible(condition);
        if (total <= 0) {
            return PageResult.of(List.of(), 0, q);
        }
        int pageNum = q.clampPageNum(total);
        long offset = (long) (pageNum - 1) * pageSize;
        List<Meeting> rows = meetingMapper.selectVisiblePage(condition.withPage(pageSize, offset));
        List<MeetingVO> list = new ArrayList<>();
        if (rows != null) {
            for (Meeting meeting : rows) {
                MeetingTranscription transcription = transcriptionMapper.selectLatest(tenantId, meeting.getId());
                MeetingMinute minute = minuteMapper.selectByMeeting(tenantId, meeting.getId());
                list.add(toMeetingVO(meeting, false, transcription, minute));
            }
        }
        return PageResult.of(list, total, pageNum, pageSize);
    }

    // =====================================================================
    // 10.3 会议详情
    // =====================================================================

    @Override
    public MeetingVO detail(String meetingId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        MeetingTranscription transcription = transcriptionMapper.selectLatest(tenantId, meeting.getId());
        MeetingMinute minute = minuteMapper.selectByMeeting(tenantId, meeting.getId());
        return toMeetingVO(meeting, true, transcription, minute);
    }

    // =====================================================================
    // 10.4 发起语音转写
    // =====================================================================

    @Override
    @Transactional
    public TranscriptionAcceptedVO startTranscription(String meetingId, StartTranscriptionRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        String source = request.getSource() == null ? "" : request.getSource().trim();
        if (!"UPLOAD".equals(source) && !"FEISHU_MINUTES".equals(source)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "source must be UPLOAD or FEISHU_MINUTES");
        }
        Long fileId = null;
        String minutesToken = "";
        if ("UPLOAD".equals(source)) {
            if (!StringUtils.hasText(request.getFileId())) {
                throw BizException.of(ErrorCode.PARAM_MISSING, "fileId is required when source=UPLOAD");
            }
            fileId = parseId(request.getFileId(), "fileId");
            validateAudioFile(tenantIdText, fileId, request.getFileId().trim());
        } else {
            if (!StringUtils.hasText(request.getMinutesToken())) {
                throw BizException.of(ErrorCode.PARAM_MISSING, "minutesToken is required when source=FEISHU_MINUTES");
            }
            minutesToken = request.getMinutesToken().trim();
            if (minutesToken.length() > 256) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "minutesToken must be at most 256 characters");
            }
        }
        String language = StringUtils.hasText(request.getLanguage()) ? request.getLanguage().trim() : "auto";
        if (!"auto".equals(language) && !"zh".equals(language) && !"en".equals(language)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "language must be auto, zh or en");
        }
        List<String> hotWords = normalizeHotWords(request.getHotWords());

        if (transcriptionMapper.selectInProgress(tenantId, meeting.getId()) != null) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "a transcription is already in progress for meeting: " + meetingId);
        }

        long transcriptionId = SnowflakeIdGenerator.nextId();
        Map<String, Object> taskInput = new LinkedHashMap<>();
        taskInput.put("operation", "TRANSCRIPTION");
        taskInput.put("meetingId", String.valueOf(meeting.getId()));
        taskInput.put("transcriptionId", String.valueOf(transcriptionId));
        taskInput.put("source", source);
        if (fileId != null) {
            taskInput.put("fileId", String.valueOf(fileId));
        }
        if (StringUtils.hasText(minutesToken)) {
            taskInput.put("minutesToken", minutesToken);
        }
        taskInput.put("language", language);
        taskInput.put("hotWords", hotWords);
        TaskPort.TaskCreated task = taskPort.createTask(new TaskPort.CreateTaskCommand(
                "MEETING_MINUTES", truncate("语音转写：" + nullToEmpty(meeting.getTitle()), 128),
                tenantIdText, String.valueOf(userId), taskInput));

        MeetingTranscription transcription = new MeetingTranscription();
        transcription.setId(transcriptionId);
        transcription.setTenantId(tenantId);
        transcription.setMeetingId(meeting.getId());
        transcription.setSource(source);
        transcription.setFileId(fileId);
        transcription.setMinutesToken(minutesToken);
        transcription.setLanguage(language);
        transcription.setHotWords(writeJson(hotWords));
        transcription.setTaskId(task == null ? null : parseLongOrNull(task.taskId()));
        transcription.setCreatedBy(userId);
        transcriptionMapper.insertTranscription(transcription);

        meetingMapper.updateStatus(meeting.getId(), tenantId, "TRANSCRIBING", "{}");

        audit(principal, "meeting.transcription.start", String.valueOf(meeting.getId()),
                AuditOutcome.success("transcriptionId=" + transcriptionId + ",source=" + source));

        TranscriptionAcceptedVO vo = new TranscriptionAcceptedVO();
        vo.setTranscriptionId(String.valueOf(transcriptionId));
        vo.setTaskId(task == null || task.taskId() == null ? "" : task.taskId());
        vo.setStatus("CREATED");
        return vo;
    }

    // =====================================================================
    // 10.5 查询转写结果
    // =====================================================================

    @Override
    public TranscriptVO transcript(String meetingId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        MeetingTranscription transcription = transcriptionMapper.selectLatest(tenantId, meeting.getId());
        if (transcription == null) {
            return new TranscriptVO();
        }
        return toTranscriptVO(tenantId, transcription);
    }

    // =====================================================================
    // 10.6 校正发言人
    // =====================================================================

    @Override
    @Transactional
    public SpeakerCorrectionVO updateSpeakers(String meetingId, UpdateSpeakersRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        List<UpdateSpeakersRequest.SpeakerRename> speakerRenames =
                request.getSpeakers() == null ? List.of() : request.getSpeakers();
        List<UpdateSpeakersRequest.SegmentSpeaker> segmentCorrections =
                request.getSegments() == null ? List.of() : request.getSegments();
        if (speakerRenames.isEmpty() && segmentCorrections.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "at least one of speakers or segments is required");
        }
        for (UpdateSpeakersRequest.SpeakerRename rename : speakerRenames) {
            if (rename == null || !StringUtils.hasText(rename.getSpeakerId())
                    || !StringUtils.hasText(rename.getSpeakerName())) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "speakers[].speakerId and speakerName are required");
            }
            if (rename.getSpeakerName().trim().length() > 64) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "speakerName must be at most 64 characters");
            }
        }
        for (UpdateSpeakersRequest.SegmentSpeaker correction : segmentCorrections) {
            if (correction == null || !StringUtils.hasText(correction.getSegmentId())
                    || !StringUtils.hasText(correction.getSpeakerName())) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "segments[].segmentId and speakerName are required");
            }
            if (correction.getSpeakerName().trim().length() > 64) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "speakerName must be at most 64 characters");
            }
        }

        MeetingTranscription transcription = transcriptionMapper.selectLatest(tenantId, meeting.getId());
        if (transcription == null || !"COMPLETED".equals(transcription.getStatus())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "transcription is not completed yet",
                    "会议转写尚未完成，请等待转写完成后再校对发言人");
        }
        List<TranscriptSpeakerVO> speakers = parseSpeakers(transcription.getSpeakers());
        Map<String, TranscriptSpeakerVO> speakerById = new LinkedHashMap<>();
        for (TranscriptSpeakerVO speaker : speakers) {
            speakerById.put(speaker.getSpeakerId(), speaker);
        }
        List<Long> segmentIds = new ArrayList<>();
        for (UpdateSpeakersRequest.SpeakerRename rename : speakerRenames) {
            String speakerId = rename.getSpeakerId().trim();
            if (!speakerById.containsKey(speakerId)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "unknown speakerId: " + speakerId);
            }
        }
        for (UpdateSpeakersRequest.SegmentSpeaker correction : segmentCorrections) {
            long segmentId = parseId(correction.getSegmentId(), "segmentId");
            if (segmentMapper.selectInTranscription(tenantId, transcription.getId(), segmentId) == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "unknown segmentId: " + correction.getSegmentId());
            }
            segmentIds.add(segmentId);
        }

        int updatedSegments = 0;
        for (UpdateSpeakersRequest.SpeakerRename rename : speakerRenames) {
            String speakerId = rename.getSpeakerId().trim();
            String speakerName = rename.getSpeakerName().trim();
            TranscriptSpeakerVO speaker = speakerById.get(speakerId);
            speaker.setSpeakerName(speakerName);
            updatedSegments += segmentMapper.updateSpeakerNameBySpeakerId(
                    tenantId, transcription.getId(), speakerId, speakerName);
        }
        if (!speakerRenames.isEmpty()) {
            transcriptionMapper.updateSpeakers(transcription.getId(), tenantId, writeJson(speakers));
        }
        for (int i = 0; i < segmentCorrections.size(); i++) {
            String speakerName = segmentCorrections.get(i).getSpeakerName().trim();
            updatedSegments += segmentMapper.updateSpeakerNameBySegmentId(
                    tenantId, transcription.getId(), segmentIds.get(i), speakerName);
        }

        audit(principal, "meeting.speakers.update", String.valueOf(meeting.getId()),
                AuditOutcome.success("updatedSegments=" + updatedSegments));
        SpeakerCorrectionVO vo = new SpeakerCorrectionVO();
        vo.setSpeakers(speakers);
        vo.setUpdatedSegments(updatedSegments);
        return vo;
    }

    // =====================================================================
    // 10.7 生成会议纪要
    // =====================================================================

    @Override
    @Transactional
    public TaskAcceptedVO generateMinutes(String meetingId, GenerateMinutesRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        MeetingTranscription transcription = transcriptionMapper.selectLatest(tenantId, meeting.getId());
        if (transcription == null || !"COMPLETED".equals(transcription.getStatus())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "transcription is not completed yet",
                    "会议转写尚未完成，请先完成转写再生成纪要");
        }
        MeetingMinute minute = minuteMapper.selectByMeeting(tenantId, meeting.getId());
        if (minute != null && "GENERATING".equals(minute.getStatus())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "minutes generation is already in progress");
        }
        GenerateMinutesRequest req = request == null ? new GenerateMinutesRequest() : request;
        Long requestTemplateId = parseOptionalId(req.getTemplateId(), "templateId");
        long minuteId = minute == null ? SnowflakeIdGenerator.nextId() : minute.getId();
        Long effectiveTemplateId = requestTemplateId != null ? requestTemplateId : meeting.getTemplateId();

        Map<String, Object> taskInput = new LinkedHashMap<>();
        taskInput.put("operation", "GENERATE_MINUTES");
        taskInput.put("meetingId", String.valueOf(meeting.getId()));
        taskInput.put("minutesId", String.valueOf(minuteId));
        taskInput.put("transcriptionId", String.valueOf(transcription.getId()));
        if (effectiveTemplateId != null) {
            taskInput.put("templateId", String.valueOf(effectiveTemplateId));
        }
        if (StringUtils.hasText(req.getInstruction())) {
            taskInput.put("instruction", req.getInstruction().trim());
        }
        TaskPort.TaskCreated task = taskPort.createTask(new TaskPort.CreateTaskCommand(
                "MEETING_MINUTES", truncate("生成会议纪要：" + nullToEmpty(meeting.getTitle()), 128),
                tenantIdText, String.valueOf(userId), taskInput));

        if (minute == null) {
            MeetingMinute newMinute = new MeetingMinute();
            newMinute.setId(minuteId);
            newMinute.setTenantId(tenantId);
            newMinute.setMeetingId(meeting.getId());
            newMinute.setStatus("GENERATING");
            newMinute.setVersion(0);
            newMinute.setProgress(10);
            newMinute.setTemplateId(effectiveTemplateId);
            newMinute.setSummary("");
            newMinute.setKeyPoints("[]");
            newMinute.setResolutions("[]");
            newMinute.setActionItems("[]");
            minuteMapper.insertMinute(newMinute);
        } else {
            minuteMapper.markGenerating(minute.getId(), tenantId, effectiveTemplateId);
        }
        meetingMapper.updateStatus(meeting.getId(), tenantId, "MINUTES_GENERATING", "{}");

        audit(principal, "meeting.minutes.generate", String.valueOf(meeting.getId()),
                AuditOutcome.success("minutesId=" + minuteId + ",transcriptionId=" + transcription.getId()));

        TaskAcceptedVO vo = new TaskAcceptedVO();
        vo.setTaskId(task == null || task.taskId() == null ? "" : task.taskId());
        vo.setStatus("CREATED");
        return vo;
    }

    // =====================================================================
    // 10.8 查询当前纪要
    // =====================================================================

    @Override
    public MinutesVO minutes(String meetingId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        MeetingMinute minute = minuteMapper.selectByMeeting(tenantId, meeting.getId());
        if (minute == null) {
            return MinutesVO.none(String.valueOf(meeting.getId()));
        }
        return toMinutesVO(minute);
    }

    // =====================================================================
    // 10.9 编辑纪要
    // =====================================================================

    @Override
    @Transactional
    public MinutesVO updateMinutes(String meetingId, UpdateMinutesRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (request.getVersion() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "version is required");
        }
        MeetingMinute minute = minuteMapper.selectByMeeting(tenantId, meeting.getId());
        long minuteId;
        int expectedVersion;
        if (minute == null) {
            // 未生成过纪要时允许手动创建第一版（版本号视为 0），便于暂时无法自动生成时仍能保存并分发
            if (request.getVersion().intValue() != 0) {
                throw BizException.of(ErrorCode.STATE_CONFLICT,
                        "minutes version mismatch: request " + request.getVersion() + ", current 0");
            }
            expectedVersion = 0;
            minuteId = SnowflakeIdGenerator.nextId();
            MeetingMinute created = new MeetingMinute();
            created.setId(minuteId);
            created.setTenantId(tenantId);
            created.setMeetingId(meeting.getId());
            created.setStatus("DRAFT");
            created.setVersion(0);
            created.setProgress(0);
            created.setTemplateId(meeting.getTemplateId());
            created.setSummary("");
            created.setKeyPoints("[]");
            created.setResolutions("[]");
            created.setActionItems("[]");
            minuteMapper.insertMinute(created);
            minute = created;
        } else {
            if ("GENERATING".equals(minute.getStatus())) {
                throw BizException.of(ErrorCode.STATE_CONFLICT, "minutes is being generated, please retry later");
            }
            expectedVersion = minute.getVersion() == null ? 0 : minute.getVersion();
            if (request.getVersion().intValue() != expectedVersion) {
                throw BizException.of(ErrorCode.STATE_CONFLICT,
                        "minutes version mismatch: request " + request.getVersion() + ", current " + expectedVersion);
            }
            minuteId = minute.getId();
        }

        // 未传字段保持原值；显式 null 清空（summary -> ""，列表 -> []）
        String summary = request.isSummarySet() ? nullToEmpty(request.getSummary()) : nullToEmpty(minute.getSummary());
        List<String> keyPoints = request.isKeyPointsSet()
                ? normalizeKeyPoints(request.getKeyPoints())
                : parseStringList(minute.getKeyPoints());
        List<MinuteResolutionVO> resolutions = request.isResolutionsSet()
                ? normalizeResolutions(request.getResolutions())
                : parseResolutions(minute.getResolutions());
        List<MinuteActionItemVO> actionItems = request.isActionItemsSet()
                ? normalizeActionItems(tenantIdText, request.getActionItems())
                : parseActionItems(minute.getActionItems());

        String keyPointsJson = writeJson(keyPoints);
        String resolutionsJson = writeJson(resolutions);
        String actionItemsJson = writeJson(actionItems);
        int newVersion = expectedVersion + 1;
        // 人工编辑后纪要回到 DRAFT（若原为 CONFIRMED 则清空确认信息），确认动作由 10.11 分发执行器完成
        String newStatus = "DRAFT";

        int updated = minuteMapper.updateWithVersion(minuteId, tenantId, summary, keyPointsJson,
                resolutionsJson, actionItemsJson, newStatus, null, "", null, expectedVersion);
        if (updated == 0) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "minutes was modified concurrently, please refresh and retry");
        }

        MeetingMinuteVersion version = new MeetingMinuteVersion();
        version.setId(SnowflakeIdGenerator.nextId());
        version.setTenantId(tenantId);
        version.setMinuteId(minuteId);
        version.setMeetingId(meeting.getId());
        version.setVersion(newVersion);
        version.setSummary(summary);
        version.setKeyPoints(keyPointsJson);
        version.setResolutions(resolutionsJson);
        version.setActionItems(actionItemsJson);
        version.setChangeType("MANUAL_EDIT");
        version.setCreatedBy(userId);
        version.setCreatedByName(truncate(resolveUserName(principal, tenantIdText), 64));
        minuteVersionMapper.insertVersion(version);

        audit(principal, "meeting.minutes.update", String.valueOf(meeting.getId()),
                AuditOutcome.success("minutesId=" + minuteId + ",version=" + newVersion));

        MeetingMinute reloaded = minuteMapper.selectByMeeting(tenantId, meeting.getId());
        if (reloaded != null) {
            return toMinutesVO(reloaded);
        }
        minute.setId(minuteId);
        minute.setVersion(newVersion);
        minute.setStatus(newStatus);
        minute.setSummary(summary);
        minute.setKeyPoints(keyPointsJson);
        minute.setResolutions(resolutionsJson);
        minute.setActionItems(actionItemsJson);
        minute.setConfirmedBy(null);
        minute.setConfirmedByName("");
        minute.setConfirmedAt(null);
        return toMinutesVO(minute);
    }

    @Override
    @Transactional
    public void deleteMinutes(String meetingId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        MeetingMinute minute = minuteMapper.selectByMeeting(tenantId, meeting.getId());
        if (minute == null) {
            throw BizException.notFound("minutes not found for meeting: " + meetingId);
        }
        if ("GENERATING".equals(minute.getStatus())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "minutes is being generated, please retry later");
        }
        minuteVersionMapper.deleteByMeeting(tenantId, meeting.getId());
        minuteMapper.deleteByMeeting(tenantId, meeting.getId());
        MeetingTranscription latest = transcriptionMapper.selectLatest(tenantId, meeting.getId());
        boolean hasTranscript = latest != null && "COMPLETED".equals(latest.getStatus());
        meetingMapper.updateStatus(meeting.getId(), tenantId, hasTranscript ? "TRANSCRIBED" : "CREATED", "{}");
        audit(principal, "meeting.minutes.delete", String.valueOf(meeting.getId()),
                AuditOutcome.success("minutesId=" + minute.getId() + ",version="
                        + (minute.getVersion() == null ? 0 : minute.getVersion())));
    }

    // =====================================================================
    // 10.10 纪要版本记录
    // =====================================================================

    @Override
    public PageResult<MinutesVersionVO> minuteVersions(String meetingId, PageQuery pageQuery) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        PageQuery q = pageQuery == null ? new PageQuery() : pageQuery;
        int pageSize = q.resolvedPageSize();
        boolean asc = q.isAsc();
        q.requireAllowedSortBy(MINUTE_VERSION_SORT_FIELDS);

        long total = minuteVersionMapper.countByMeeting(tenantId, meeting.getId());
        if (total <= 0) {
            return PageResult.of(List.of(), 0, q);
        }
        int pageNum = q.clampPageNum(total);
        long offset = (long) (pageNum - 1) * pageSize;
        List<MeetingMinuteVersion> rows = minuteVersionMapper.selectPage(
                tenantId, meeting.getId(), asc, pageSize, offset);
        List<MinutesVersionVO> list = new ArrayList<>();
        if (rows != null) {
            for (MeetingMinuteVersion row : rows) {
                MinutesVersionVO vo = new MinutesVersionVO();
                vo.setVersion(row.getVersion() == null ? 0 : row.getVersion());
                vo.setSummary(nullToEmpty(row.getSummary()));
                vo.setChangeType(nullToEmpty(row.getChangeType()));
                vo.setCreatedBy(row.getCreatedBy() == null ? "" : String.valueOf(row.getCreatedBy()));
                vo.setCreatedByName(nullToEmpty(row.getCreatedByName()));
                vo.setCreatedAt(TimeFormat.gmt(row.getCreatedAt()));
                list.add(vo);
            }
        }
        return PageResult.of(list, total, pageNum, pageSize);
    }

    // =====================================================================
    // 10.11 分发纪要（创建 MINUTES_DISTRIBUTE 确认单并返回 202）
    // =====================================================================

    @Override
    @Transactional
    public ConfirmationRefVO distribute(String meetingId, DistributeMinutesRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        Meeting meeting = requireVisibleMeeting(tenantId, userId, principal.userId(), meetingId, principal);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (request.getMinutesVersion() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "minutesVersion is required");
        }
        MeetingMinute minute = minuteMapper.selectByMeeting(tenantId, meeting.getId());
        if (minute == null) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "minutes not generated yet for meeting: " + meetingId);
        }
        if ("GENERATING".equals(minute.getStatus())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "minutes is being generated, please retry later");
        }
        int currentVersion = minute.getVersion() == null ? 0 : minute.getVersion();
        if (request.getMinutesVersion().intValue() != currentVersion) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "minutesVersion mismatch: request " + request.getMinutesVersion() + ", current " + currentVersion);
        }

        List<MinuteActionItemVO> actionItems = parseActionItems(minute.getActionItems());
        String message = request.getMessage() == null ? "" : request.getMessage();
        boolean createWorkItems = request.getCreateWorkItems() == null || request.getCreateWorkItems();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("meetingId", String.valueOf(meeting.getId()));
        payload.put("meetingTitle", nullToEmpty(meeting.getTitle()));
        payload.put("minutesId", String.valueOf(minute.getId()));
        payload.put("minutesVersion", currentVersion);
        payload.put("summary", nullToEmpty(minute.getSummary()));
        payload.put("keyPoints", parseStringList(minute.getKeyPoints()));
        payload.put("actionItems", actionItems);
        payload.put("createWorkItems", createWorkItems);
        payload.put("message", message);
        String senderName = resolveUserName(principal, tenantIdText);
        payload.put("senderName", senderName);

        OffsetDateTime expiresAt = OffsetDateTime.now(ZoneOffset.UTC).plusHours(24);
        String title = truncate("分发会议纪要：" + nullToEmpty(meeting.getTitle()), 128);
        String summaryText = truncate("发送人：" + senderName + "；分发《"
                + nullToEmpty(meeting.getTitle()) + "》纪要 v" + currentVersion, 300);

        ConfirmationPort.CreatedConfirmation created = confirmationPort.create(
                new ConfirmationPort.CreateConfirmationCommand(
                        tenantIdText, String.valueOf(userId),
                        ConfirmationConfirmationType.MINUTES_DISTRIBUTE,
                        title, summaryText, ConfirmationRiskLevel.MEDIUM,
                        payload, DISTRIBUTE_EDITABLE_FIELDS, expiresAt, null, null));
        if (created == null || !StringUtils.hasText(created.confirmationId())) {
            throw BizException.internal("confirmation service returned empty confirmationId");
        }

        audit(principal, "meeting.minutes.distribute", String.valueOf(meeting.getId()),
                AuditOutcome.success("confirmationId=" + created.confirmationId() + ",minutesVersion=" + currentVersion));

        // 步骤4「确认并分发」已由用户确认，直接自动审批执行，不再进入日程管理/消息通知二次确认
        autoApproveDistribution(created.confirmationId());

        ConfirmationRefVO vo = new ConfirmationRefVO();
        vo.setConfirmationId(created.confirmationId());
        vo.setStatus(StringUtils.hasText(created.status()) ? created.status() : "PENDING");
        vo.setExpiresAt(TimeFormat.gmt(created.expiresAt() != null ? created.expiresAt() : expiresAt));
        return vo;
    }

    /** 自动审批刚创建的纪要分发确认单；事务提交后再触发，避免异步执行器读不到 EXECUTING 记录 */
    private void autoApproveDistribution(String confirmationIdText) {
        Runnable approve = () -> {
            try {
                confirmationService.decide(confirmationIdText, new DecisionRequest("APPROVE", "", null, 0));
            } catch (Exception e) {
                log.warn("auto approve minutes distribution failed, confirmationId={}", confirmationIdText, e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    approve.run();
                }
            });
        } else {
            approve.run();
        }
    }

    // =====================================================================
    // 会议访问控制与参与者
    // =====================================================================

    private Meeting requireVisibleMeeting(long tenantId, long userId, String userIdText, String meetingIdRaw,
                                          UserPrincipal principal) {
        long meetingId = parseId(meetingIdRaw, "meetingId");
        Meeting meeting = meetingMapper.selectActive(meetingId, tenantId);
        if (meeting == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "meeting not found: " + meetingIdRaw);
        }
        if (!canAccess(meeting, userId, userIdText, principal)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "no access to meeting: " + meetingIdRaw);
        }
        return meeting;
    }

    /** 可见性：创建者、主持人、参会人，或数据范围为全租户（role.data_scope=ALL）的管理者/平台管理员 */
    private boolean canAccess(Meeting meeting, long userId, String userIdText, UserPrincipal principal) {
        if (dataScopeService.isAllScope(principal)) {
            return true;
        }
        if (meeting.getCreatorId() != null && meeting.getCreatorId() == userId) {
            return true;
        }
        if (meeting.getHostId() != null && meeting.getHostId() == userId) {
            return true;
        }
        for (ParticipantVO participant : parseParticipants(meeting.getParticipants())) {
            if (userIdText.equals(participant.getUserId())) {
                return true;
            }
        }
        return false;
    }

    private List<ParticipantVO> buildParticipants(String tenantIdText, CreateMeetingRequest request) {
        List<ParticipantVO> participants = new ArrayList<>();
        List<String> userIds = request.getParticipantUserIds();
        if (userIds != null && !userIds.isEmpty()) {
            LinkedHashSet<String> uniqueIds = new LinkedHashSet<>();
            for (String raw : userIds) {
                long id = parseId(raw, "participantUserIds");
                uniqueIds.add(String.valueOf(id));
            }
            List<UserDirectoryPort.UserInfo> users = userDirectoryPort.findByIds(tenantIdText, uniqueIds);
            Map<String, UserDirectoryPort.UserInfo> userMap = new LinkedHashMap<>();
            if (users != null) {
                for (UserDirectoryPort.UserInfo user : users) {
                    if (user != null && user.userId() != null) {
                        userMap.put(user.userId(), user);
                    }
                }
            }
            for (String id : uniqueIds) {
                UserDirectoryPort.UserInfo user = userMap.get(id);
                if (user == null) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "unknown participant userId: " + id);
                }
                ParticipantVO participant = new ParticipantVO();
                participant.setParticipantId(String.valueOf(SnowflakeIdGenerator.nextId()));
                participant.setUserId(id);
                participant.setName(nullToEmpty(user.name()));
                participant.setEmail(nullToEmpty(user.email()));
                participant.setAttendeeType("INTERNAL");
                participants.add(participant);
            }
        }
        List<String> emails = request.getParticipantEmails();
        if (emails != null && !emails.isEmpty()) {
            LinkedHashSet<String> seenEmails = new LinkedHashSet<>();
            for (String raw : emails) {
                if (!StringUtils.hasText(raw)) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "participantEmails must not contain blank items");
                }
                String email = raw.trim();
                if (!seenEmails.add(email.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                ParticipantVO participant = new ParticipantVO();
                participant.setParticipantId(String.valueOf(SnowflakeIdGenerator.nextId()));
                participant.setUserId("");
                participant.setName("");
                participant.setEmail(email);
                participant.setAttendeeType("EXTERNAL");
                participants.add(participant);
            }
        }
        return participants;
    }

    // =====================================================================
    // 10.4 录音文件校验
    // =====================================================================

    private void validateAudioFile(String tenantIdText, long fileId, String fileIdRaw) {
        FileServicePort.FileMeta meta = fileServicePort.findById(tenantIdText, String.valueOf(fileId))
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND, "audio file not found: " + fileIdRaw));
        String status = meta.status() == null ? "" : meta.status().trim().toUpperCase(Locale.ROOT);
        if ("REJECTED".equals(status)) {
            throw BizException.of(ErrorCode.FILE_REJECTED, "audio file rejected by security scan: " + fileIdRaw);
        }
        if (!"AVAILABLE".equals(status)) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "audio file is not ready: status=" + status);
        }
        if (!"MEETING_AUDIO".equalsIgnoreCase(nullToEmpty(meta.bizType()).trim())) {
            throw BizException.of(ErrorCode.UNSUPPORTED_MEDIA,
                    "file is not a MEETING_AUDIO file: bizType=" + meta.bizType());
        }
        if (meta.sizeBytes() > MAX_AUDIO_BYTES) {
            throw BizException.of(ErrorCode.PAYLOAD_TOO_LARGE,
                    "audio file exceeds 200MB: sizeBytes=" + meta.sizeBytes());
        }
        String name = nullToEmpty(meta.name()).toLowerCase(Locale.ROOT);
        String mime = nullToEmpty(meta.mimeType()).toLowerCase(Locale.ROOT);
        boolean allowedExtension = name.endsWith(".m4a") || name.endsWith(".mp3") || name.endsWith(".wav");
        boolean allowedMime = mime.startsWith("audio/");
        if (!allowedExtension && !allowedMime) {
            throw BizException.of(ErrorCode.UNSUPPORTED_MEDIA,
                    "unsupported audio format: name=" + meta.name() + ", mimeType=" + meta.mimeType());
        }
    }

    // =====================================================================
    // 10.9 纪要内容规范化
    // =====================================================================

    private static List<String> normalizeKeyPoints(List<String> keyPoints) {
        List<String> normalized = new ArrayList<>();
        if (keyPoints == null) {
            return normalized;
        }
        for (String keyPoint : keyPoints) {
            if (!StringUtils.hasText(keyPoint)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "keyPoints must not contain blank items");
            }
            normalized.add(keyPoint.trim());
        }
        return normalized;
    }

    private static List<MinuteResolutionVO> normalizeResolutions(List<MinuteResolutionVO> resolutions) {
        List<MinuteResolutionVO> normalized = new ArrayList<>();
        if (resolutions == null) {
            return normalized;
        }
        Set<String> usedIds = new LinkedHashSet<>();
        int seq = 0;
        for (MinuteResolutionVO item : resolutions) {
            if (item == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "resolutions must not contain null items");
            }
            String content = item.getContent() == null ? "" : item.getContent().trim();
            if (content.isEmpty()) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "resolutions[].content is required");
            }
            String id = item.getResolutionId() == null ? "" : item.getResolutionId().trim();
            if (id.isEmpty()) {
                do {
                    seq++;
                    id = "r_" + seq;
                } while (usedIds.contains(id));
            } else if (usedIds.contains(id)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "duplicate resolutionId: " + id);
            }
            usedIds.add(id);
            MinuteResolutionVO out = new MinuteResolutionVO();
            out.setResolutionId(id);
            out.setContent(content);
            out.setSourceSegmentId(item.getSourceSegmentId() == null ? "" : item.getSourceSegmentId().trim());
            out.setPendingConfirm(Boolean.TRUE.equals(item.getPendingConfirm()));
            normalized.add(out);
        }
        return normalized;
    }

    private List<MinuteActionItemVO> normalizeActionItems(String tenantIdText, List<MinuteActionItemVO> actionItems) {
        List<MinuteActionItemVO> normalized = new ArrayList<>();
        if (actionItems == null) {
            return normalized;
        }
        Set<String> usedIds = new LinkedHashSet<>();
        int seq = 0;
        for (MinuteActionItemVO item : actionItems) {
            if (item == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "actionItems must not contain null items");
            }
            String title = item.getTitle() == null ? "" : item.getTitle().trim();
            if (title.isEmpty()) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "actionItems[].title is required");
            }
            String id = item.getActionItemId() == null ? "" : item.getActionItemId().trim();
            if (id.isEmpty()) {
                do {
                    seq++;
                    id = "ai_" + seq;
                } while (usedIds.contains(id));
            } else if (usedIds.contains(id)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "duplicate actionItemId: " + id);
            }
            usedIds.add(id);

            boolean ownerPending = Boolean.TRUE.equals(item.getOwnerPending());
            boolean duePending = Boolean.TRUE.equals(item.getDuePending());
            boolean confirmed = Boolean.TRUE.equals(item.getConfirmed());
            if (confirmed && (ownerPending || duePending)) {
                throw BizException.of(ErrorCode.PARAM_INVALID,
                        "actionItem cannot be confirmed while ownerPending or duePending is true: " + id);
            }

            List<String> ownerIds = new ArrayList<>();
            List<String> ownerNames = new ArrayList<>();
            if (item.getOwnerIds() != null && !item.getOwnerIds().isEmpty()) {
                // 多责任人：逐个校验用户并解析姓名，去重后按选中顺序保存
                Set<String> seen = new LinkedHashSet<>();
                for (String rawOwnerId : item.getOwnerIds()) {
                    if (!StringUtils.hasText(rawOwnerId)) {
                        continue;
                    }
                    long parsedOwnerId = parseId(rawOwnerId, "actionItems[].ownerIds");
                    String resolvedOwnerId = String.valueOf(parsedOwnerId);
                    if (!seen.add(resolvedOwnerId)) {
                        continue;
                    }
                    UserDirectoryPort.UserInfo owner = userDirectoryPort.findById(tenantIdText, resolvedOwnerId)
                            .orElseThrow(() -> BizException.of(ErrorCode.PARAM_INVALID,
                                    "unknown actionItem ownerId: " + resolvedOwnerId));
                    ownerIds.add(resolvedOwnerId);
                    ownerNames.add(truncate(nullToEmpty(owner.name()), 64));
                }
            } else if (item.getOwnerNames() != null && !item.getOwnerNames().isEmpty()) {
                // 手填多个责任人姓名：唯一命中同租户平台用户时补绑 userId，确保待办归属到责任人
                List<String> rawNames = new ArrayList<>();
                for (String rawOwnerName : item.getOwnerNames()) {
                    if (StringUtils.hasText(rawOwnerName)) {
                        rawNames.add(rawOwnerName.trim());
                    }
                }
                Map<String, String> resolvedByName = resolveUserIdsByNames(tenantIdText, rawNames);
                for (String rawName : rawNames) {
                    ownerIds.add(resolvedByName.getOrDefault(rawName, ""));
                    ownerNames.add(truncate(rawName, 64));
                }
            } else if (StringUtils.hasText(item.getOwnerId())) {
                long parsedOwnerId = parseId(item.getOwnerId(), "actionItems[].ownerId");
                final String resolvedOwnerId = String.valueOf(parsedOwnerId);
                UserDirectoryPort.UserInfo owner = userDirectoryPort.findById(tenantIdText, resolvedOwnerId)
                        .orElseThrow(() -> BizException.of(ErrorCode.PARAM_INVALID,
                                "unknown actionItem ownerId: " + resolvedOwnerId));
                ownerIds.add(resolvedOwnerId);
                ownerNames.add(truncate(nullToEmpty(owner.name()), 64));
            } else if (StringUtils.hasText(item.getOwnerName())) {
                // 手填纪要待办：唯一命中同租户平台用户时补绑 userId，否则保留手填姓名
                String rawName = item.getOwnerName().trim();
                ownerIds.add(resolveUserIdsByNames(tenantIdText, List.of(rawName)).getOrDefault(rawName, ""));
                ownerNames.add(truncate(rawName, 64));
            }
            String ownerId = ownerIds.isEmpty() ? "" : ownerIds.get(0);
            String ownerName = truncate(String.join("、", ownerNames), 64);

            String dueTime = "";
            if (StringUtils.hasText(item.getDueTime())) {
                LocalDateTime parsedDueTime;
                try {
                    parsedDueTime = LocalDateTime.parse(item.getDueTime().trim(), GMT_DATE_TIME);
                } catch (DateTimeParseException e) {
                    throw BizException.of(ErrorCode.PARAM_INVALID,
                            "actionItems[].dueTime must match yyyy-MM-dd HH:mm:ss (GMT): " + item.getDueTime());
                }
                dueTime = TimeFormat.gmt(parsedDueTime.atOffset(ZoneOffset.UTC));
            }

            String priority = item.getPriority() == null || item.getPriority().trim().isEmpty()
                    ? "MEDIUM" : item.getPriority().trim().toUpperCase(Locale.ROOT);
            if (!PRIORITIES.contains(priority)) {
                throw BizException.of(ErrorCode.PARAM_INVALID,
                        "actionItems[].priority must be LOW, MEDIUM, HIGH or URGENT: " + item.getPriority());
            }

            MinuteActionItemVO out = new MinuteActionItemVO();
            out.setActionItemId(id);
            out.setTitle(title);
            out.setDescription(item.getDescription() == null ? "" : item.getDescription());
            out.setOwnerId(ownerId);
            out.setOwnerName(ownerName);
            out.setOwnerIds(ownerIds);
            out.setOwnerNames(ownerNames);
            out.setOwnerPending(ownerPending);
            out.setDueTime(dueTime);
            out.setDuePending(duePending);
            out.setPriority(priority);
            out.setSourceSegmentId(item.getSourceSegmentId() == null ? "" : item.getSourceSegmentId().trim());
            out.setConfirmed(confirmed);
            normalized.add(out);
        }
        return normalized;
    }

    /** 按姓名/邮箱批量解析同租户唯一 ACTIVE 用户，未命中或同名多人不自动绑定 */
    private Map<String, String> resolveUserIdsByNames(String tenantIdText, List<String> names) {
        Map<String, String> result = new LinkedHashMap<>();
        if (names == null || names.isEmpty()) {
            return result;
        }
        try {
            List<UserDirectoryPort.UserMatch> matches = userDirectoryPort.resolveByTokens(tenantIdText, names);
            if (matches == null) {
                return result;
            }
            for (UserDirectoryPort.UserMatch match : matches) {
                if (match.status() == UserDirectoryPort.MatchStatus.MATCHED
                        && match.user() != null && StringUtils.hasText(match.token())
                        && StringUtils.hasText(match.user().userId())) {
                    result.put(match.token().trim(), match.user().userId());
                }
            }
        } catch (Exception e) {
            log.warn("resolve action item owners by name failed", e);
        }
        return result;
    }

    private static List<String> normalizeHotWords(List<String> hotWords) {
        List<String> normalized = new ArrayList<>();
        if (hotWords == null || hotWords.isEmpty()) {
            return normalized;
        }
        if (hotWords.size() > 50) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "hotWords must contain at most 50 items");
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String hotWord : hotWords) {
            if (!StringUtils.hasText(hotWord)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "hotWords must not contain blank items");
            }
            String trimmed = hotWord.trim();
            if (trimmed.length() > 20) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "each hotWord must be at most 20 characters");
            }
            unique.add(trimmed);
        }
        normalized.addAll(unique);
        return normalized;
    }

    // =====================================================================
    // VO 组装与 JSON 解析
    // =====================================================================

    private MeetingVO toMeetingVO(Meeting meeting, boolean includeParticipants,
                                  MeetingTranscription transcription, MeetingMinute minute) {
        MeetingVO vo = new MeetingVO();
        vo.setMeetingId(meeting.getId() == null ? "" : String.valueOf(meeting.getId()));
        vo.setTitle(nullToEmpty(meeting.getTitle()));
        vo.setStartTime(TimeFormat.gmt(meeting.getStartTime()));
        vo.setEndTime(TimeFormat.gmt(meeting.getEndTime()));
        vo.setLocation(nullToEmpty(meeting.getLocation()));
        vo.setAgenda(nullToEmpty(meeting.getAgenda()));
        if (includeParticipants) {
            List<ParticipantVO> participants = parseParticipants(meeting.getParticipants());
            vo.setParticipants(participants);
            vo.setParticipantCount(meeting.getParticipantCount() != null
                    ? meeting.getParticipantCount() : participants.size());
        } else {
            vo.setParticipants(new ArrayList<>());
            vo.setParticipantCount(meeting.getParticipantCount() == null ? 0 : meeting.getParticipantCount());
        }
        vo.setHostId(meeting.getHostId() == null ? "" : String.valueOf(meeting.getHostId()));
        vo.setHostName(nullToEmpty(meeting.getHostName()));
        vo.setTemplateId(meeting.getTemplateId() == null ? "" : String.valueOf(meeting.getTemplateId()));
        vo.setRelatedScheduleId(meeting.getRelatedScheduleId() == null
                ? "" : String.valueOf(meeting.getRelatedScheduleId()));
        vo.setCalendarEventId(nullToEmpty(meeting.getCalendarEventId()));
        vo.setStatus(nullToEmpty(meeting.getStatus()));
        if (transcription != null) {
            TranscriptionBriefVO brief = vo.getTranscription();
            brief.setTranscriptionId(String.valueOf(transcription.getId()));
            brief.setSource(nullToEmpty(transcription.getSource()));
            brief.setStatus(nullToEmpty(transcription.getStatus()));
            brief.setProgress(transcription.getProgress() == null ? 0 : transcription.getProgress());
        }
        if (minute != null) {
            MinutesBriefVO brief = vo.getMinutes();
            brief.setMinutesId(String.valueOf(minute.getId()));
            brief.setStatus(nullToEmpty(minute.getStatus()));
            brief.setVersion(minute.getVersion() == null ? 0 : minute.getVersion());
            brief.setProgress(minute.getProgress() == null ? 0 : minute.getProgress());
        }
        vo.setFailedReason(parseFailedReason(meeting.getFailedReason()));
        vo.setCreatedAt(TimeFormat.gmt(meeting.getCreatedAt()));
        vo.setUpdatedAt(TimeFormat.gmt(meeting.getUpdatedAt()));
        return vo;
    }

    private TranscriptVO toTranscriptVO(long tenantId, MeetingTranscription transcription) {
        TranscriptVO vo = new TranscriptVO();
        vo.setTranscriptionId(String.valueOf(transcription.getId()));
        vo.setSource(nullToEmpty(transcription.getSource()));
        String status = nullToEmpty(transcription.getStatus());
        vo.setStatus(status);
        vo.setLanguage(nullToEmpty(transcription.getLanguage()));
        vo.setDurationMs(transcription.getDurationMs() == null ? 0L : transcription.getDurationMs());
        vo.setProgress(transcription.getProgress() == null ? 0 : transcription.getProgress());
        vo.setSpeakers(parseSpeakers(transcription.getSpeakers()));
        vo.setFailedReason(parseFailedReason(transcription.getFailedReason()));
        List<TranscriptSegmentVO> segmentVOs = new ArrayList<>();
        if ("COMPLETED".equals(status)) {
            List<TranscriptSegment> segments = segmentMapper.selectByTranscription(tenantId, transcription.getId());
            if (segments != null) {
                for (TranscriptSegment segment : segments) {
                    TranscriptSegmentVO segmentVO = new TranscriptSegmentVO();
                    segmentVO.setSegmentId(String.valueOf(segment.getId()));
                    segmentVO.setSeq(segment.getSeq() == null ? 0 : segment.getSeq());
                    segmentVO.setStartMs(segment.getStartMs() == null ? 0L : segment.getStartMs());
                    segmentVO.setEndMs(segment.getEndMs() == null ? 0L : segment.getEndMs());
                    segmentVO.setSpeakerId(nullToEmpty(segment.getSpeakerId()));
                    segmentVO.setSpeakerName(nullToEmpty(segment.getSpeakerName()));
                    segmentVO.setText(nullToEmpty(segment.getText()));
                    segmentVO.setConfidence(segment.getConfidence() == null
                            ? "" : segment.getConfidence().toPlainString());
                    segmentVOs.add(segmentVO);
                }
            }
        }
        vo.setSegments(segmentVOs);
        vo.setUpdatedAt(TimeFormat.gmt(transcription.getUpdatedAt()));
        return vo;
    }

    private MinutesVO toMinutesVO(MeetingMinute minute) {
        MinutesVO vo = new MinutesVO();
        vo.setMinutesId(minute.getId() == null ? "" : String.valueOf(minute.getId()));
        vo.setMeetingId(minute.getMeetingId() == null ? "" : String.valueOf(minute.getMeetingId()));
        vo.setStatus(nullToEmpty(minute.getStatus()));
        vo.setVersion(minute.getVersion() == null ? 0 : minute.getVersion());
        vo.setProgress(minute.getProgress() == null ? 0 : minute.getProgress());
        vo.setTemplateId(minute.getTemplateId() == null ? "" : String.valueOf(minute.getTemplateId()));
        vo.setSummary(nullToEmpty(minute.getSummary()));
        vo.setKeyPoints(parseStringList(minute.getKeyPoints()));
        vo.setResolutions(parseResolutions(minute.getResolutions()));
        List<MinuteActionItemVO> actionItems = parseActionItems(minute.getActionItems());
        // 兼容历史数据：仅存了 ownerId 未存 ownerName 时回填负责人姓名；补齐多责任人列表
        if (minute.getTenantId() != null) {
            String tenantText = String.valueOf(minute.getTenantId());
            for (MinuteActionItemVO item : actionItems) {
                if (item == null) {
                    continue;
                }
                if (StringUtils.hasText(item.getOwnerId()) && !StringUtils.hasText(item.getOwnerName())) {
                    userDirectoryPort.findById(tenantText, item.getOwnerId())
                            .ifPresent(user -> item.setOwnerName(truncate(nullToEmpty(user.name()), 64)));
                }
                List<String> ids = item.getOwnerIds() == null ? new ArrayList<>() : new ArrayList<>(item.getOwnerIds());
                List<String> names = item.getOwnerNames() == null ? new ArrayList<>() : new ArrayList<>(item.getOwnerNames());
                if (ids.isEmpty() && names.isEmpty()) {
                    if (StringUtils.hasText(item.getOwnerId())) {
                        ids.add(item.getOwnerId());
                    }
                    if (StringUtils.hasText(item.getOwnerName())) {
                        names.add(item.getOwnerName());
                    }
                }
                if (!names.isEmpty() && !StringUtils.hasText(item.getOwnerName())) {
                    item.setOwnerName(truncate(String.join("、", names), 64));
                }
                while (ids.size() < names.size()) {
                    ids.add("");
                }
                while (names.size() < ids.size()) {
                    names.add("");
                }
                item.setOwnerIds(ids);
                item.setOwnerNames(names);
            }
        }
        vo.setActionItems(actionItems);
        vo.setConfirmedBy(minute.getConfirmedBy() == null ? "" : String.valueOf(minute.getConfirmedBy()));
        vo.setConfirmedByName(nullToEmpty(minute.getConfirmedByName()));
        vo.setConfirmedAt(TimeFormat.gmt(minute.getConfirmedAt()));
        vo.setLastGeneratedAt(TimeFormat.gmt(minute.getLastGeneratedAt()));
        vo.setCreatedAt(TimeFormat.gmt(minute.getCreatedAt()));
        vo.setUpdatedAt(TimeFormat.gmt(minute.getUpdatedAt()));
        return vo;
    }

    private List<ParticipantVO> parseParticipants(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<ParticipantVO> stored = objectMapper.readValue(json, new TypeReference<List<ParticipantVO>>() {
            });
            List<ParticipantVO> result = new ArrayList<>();
            if (stored != null) {
                for (ParticipantVO participant : stored) {
                    if (participant == null) {
                        continue;
                    }
                    ParticipantVO copy = new ParticipantVO();
                    copy.setParticipantId(nullToEmpty(participant.getParticipantId()));
                    copy.setUserId(nullToEmpty(participant.getUserId()));
                    copy.setName(nullToEmpty(participant.getName()));
                    copy.setEmail(nullToEmpty(participant.getEmail()));
                    copy.setAttendeeType(nullToEmpty(participant.getAttendeeType()));
                    result.add(copy);
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("failed to parse meeting participants json: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<TranscriptSpeakerVO> parseSpeakers(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<TranscriptSpeakerVO> stored = objectMapper.readValue(json, new TypeReference<List<TranscriptSpeakerVO>>() {
            });
            List<TranscriptSpeakerVO> result = new ArrayList<>();
            if (stored != null) {
                for (TranscriptSpeakerVO speaker : stored) {
                    if (speaker == null) {
                        continue;
                    }
                    TranscriptSpeakerVO copy = new TranscriptSpeakerVO();
                    copy.setSpeakerId(nullToEmpty(speaker.getSpeakerId()));
                    copy.setSpeakerName(nullToEmpty(speaker.getSpeakerName()));
                    copy.setRole(nullToEmpty(speaker.getRole()));
                    result.add(copy);
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("failed to parse transcription speakers json: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<String> parseStringList(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<String> stored = objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
            return stored == null ? new ArrayList<>() : new ArrayList<>(stored);
        } catch (Exception e) {
            log.warn("failed to parse string list json: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<MinuteResolutionVO> parseResolutions(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<MinuteResolutionVO> stored = objectMapper.readValue(json, new TypeReference<List<MinuteResolutionVO>>() {
            });
            return stored == null ? new ArrayList<>() : stored;
        } catch (Exception e) {
            log.warn("failed to parse minutes resolutions json: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<MinuteActionItemVO> parseActionItems(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<MinuteActionItemVO> stored = objectMapper.readValue(json, new TypeReference<List<MinuteActionItemVO>>() {
            });
            return stored == null ? new ArrayList<>() : stored;
        } catch (Exception e) {
            log.warn("failed to parse minutes action items json: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private FailedReasonVO parseFailedReason(String json) {
        if (!StringUtils.hasText(json)) {
            return new FailedReasonVO();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            if (map == null || map.isEmpty()) {
                return new FailedReasonVO();
            }
            FailedReasonVO vo = new FailedReasonVO();
            String errorCode = asText(map.get("errorCode"));
            String errorMessage = asText(map.get("errorMessage"));
            String userTip = asText(map.get("userTip"));
            if (StringUtils.hasText(errorCode)) {
                vo.setErrorCode(errorCode);
            }
            if (StringUtils.hasText(errorMessage)) {
                vo.setErrorMessage(errorMessage);
            }
            if (StringUtils.hasText(userTip)) {
                vo.setUserTip(userTip);
            }
            return vo;
        } catch (Exception e) {
            log.warn("failed to parse failed_reason json: {}", e.getMessage());
            return new FailedReasonVO();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? List.of() : value);
        } catch (Exception e) {
            throw BizException.internal("failed to serialize json: " + e.getMessage());
        }
    }

    // =====================================================================
    // 通用工具
    // =====================================================================

    private static long principalUserId(UserPrincipal principal) {
        try {
            return Long.parseLong(principal.userId().trim());
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INVALID_TOKEN, "invalid userId in token: " + principal.userId());
        }
    }

    private static long principalTenantId(UserPrincipal principal) {
        try {
            return Long.parseLong(principal.tenantId().trim());
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INVALID_TOKEN, "invalid tenantId in token: " + principal.tenantId());
        }
    }

    private static long parseId(String raw, String field) {
        Long id = parseOptionalId(raw, field);
        if (id == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, field + " is required");
        }
        return id;
    }

    private static Long parseOptionalId(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, field + " must be a numeric id: " + raw);
        }
    }

    private static Long parseLongOrNull(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<String> normalizeIdList(List<String> values, String field) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (values != null) {
            for (String raw : values) {
                if (!StringUtils.hasText(raw)) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, field + " must not contain blank items");
                }
                result.add(String.valueOf(parseId(raw, field)));
            }
        }
        return new ArrayList<>(result);
    }

    private static List<String> normalizeStringList(List<String> values, String field) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (values != null) {
            for (String raw : values) {
                if (!StringUtils.hasText(raw)) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, field + " must not contain blank items");
                }
                result.add(raw.trim());
            }
        }
        return new ArrayList<>(result);
    }

    private static OffsetDateTime toUtc(LocalDateTime value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    /** ILIKE 模糊匹配模式：转义 % _ ! 后两端加 %（配合 SQL 的 ESCAPE '!'）。 */
    private static String likePattern(String keyword) {
        if (!StringUtils.hasText(keyword)) {
            return null;
        }
        String escaped = keyword.trim()
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private String resolveUserName(UserPrincipal principal, String tenantIdText) {
        if (StringUtils.hasText(principal.name())) {
            return principal.name().trim();
        }
        try {
            return userDirectoryPort.findById(tenantIdText, principal.userId())
                    .map(UserDirectoryPort.UserInfo::name)
                    .filter(StringUtils::hasText)
                    .orElse(principal.userId());
        } catch (Exception e) {
            return principal.userId();
        }
    }

    private void audit(UserPrincipal principal, String action, String resourceId, AuditOutcome outcome) {
        try {
            auditPort.record(new AuditPort.AuditEvent(principal.tenantId(), principal.userId(),
                    action, "MEETING", resourceId, outcome.result(), outcome.detail()));
        } catch (Exception e) {
            log.warn("failed to write audit log: action={}, resourceId={}, error={}", action, resourceId, e.getMessage());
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

    private static String asText(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
