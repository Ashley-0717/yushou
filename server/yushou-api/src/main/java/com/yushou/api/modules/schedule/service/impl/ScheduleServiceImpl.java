package com.yushou.api.modules.schedule.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.service.PreferenceService;
import com.yushou.api.auth.service.DataScopeService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.AuditPort;
import com.yushou.api.modules.common.port.ConfirmationPort;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.support.AuditOutcome;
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
import com.yushou.api.modules.schedule.service.ScheduleService;
import com.yushou.api.modules.schedule.support.ScheduleTextParser;
import com.yushou.api.modules.schedule.vo.BusySlotVO;
import com.yushou.api.modules.schedule.vo.CalendarScheduleItemVO;
import com.yushou.api.modules.schedule.vo.FreeBusyUserVO;
import com.yushou.api.modules.schedule.vo.FreeBusyVO;
import com.yushou.api.modules.schedule.vo.MeetingRoomVO;
import com.yushou.api.modules.schedule.vo.RoomAvailabilityVO;
import com.yushou.api.modules.schedule.vo.ScheduleAlternativeVO;
import com.yushou.api.modules.schedule.vo.ScheduleAttendeeVO;
import com.yushou.api.modules.schedule.vo.ScheduleCalendarVO;
import com.yushou.api.modules.schedule.vo.ScheduleConflictVO;
import com.yushou.api.modules.schedule.vo.ScheduleDraftAttendeeVO;
import com.yushou.api.modules.schedule.vo.ScheduleDraftVO;
import com.yushou.api.modules.schedule.vo.ScheduleVO;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageQuery;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 第十一章 日程管理（11.1~11.9）真实实现。
 *
 * <p>数据表：schedule_draft（11.1 解析结果 / 11.2 修改重检 / 11.3 提交创建）、schedule（11.4 列表 /
 * 11.5 详情 / 11.6 修改 / 11.7 取消）。外部依赖一律走端口：ScheduleTextParser（自然语言解析，规则优先 +
 * QwenService 补全且失败静默降级）、FeishuCalendarPort（忙闲查询，失败时降级不影响草稿创建）、
 * UserDirectoryPort（参会人匹配）、ConfirmationPort（11.3/11.6/11.7 只建确认单返回 202，不直接写飞书日历）、
 * AuditPort（写操作审计）。</p>
 *
 * <p>冲突口径：占用仅按实际参会人判定（无参会人时回落创建者，创建者代他人建日程不自动占用创建者时段）；
 * 第一位参会人冲突 → TIME_OVERLAP，其余参会人冲突 → ATTENDEE_BUSY，实体会议室冲突 → ROOM_BUSY，
 * 「线上会议」等虚拟位置免判。忙闲数据 = 飞书日历忙闲端口 + 平台内部 schedule 表，按用户合并重叠区间后
 * 截断到查询窗口输出，不泄露他人日程标题/参会人。</p>
 *
 * <p>草稿状态：缺字段 → DRAFT（不发布）；字段齐全且有冲突 → CONFLICT；字段齐全且无冲突 → READY。
 * 仅 READY 可提交创建（11.3），否则 A0430（userTip：请先解决时间冲突或补齐必填信息）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduleServiceImpl implements ScheduleService {

    /** 11.4 允许的排序字段（与 Controller 白名单一致） */
    private static final Set<String> SCHEDULE_SORT_FIELDS = PageQuery.allow("startTime");
    /** 11.3 确认单允许用户在确认阶段修改的字段（attendeeUserIds 变更须改草稿重检，不可在确认单改） */
    private static final Set<String> CALENDAR_CREATE_EDITABLE_FIELDS =
            Set.of("title", "startTime", "endTime", "location", "reminderMinutes", "priority", "description");
    /** 11.6 确认单允许用户在确认阶段修改的字段（不含 attendeeUserIds） */
    private static final Set<String> CALENDAR_UPDATE_EDITABLE_FIELDS =
            Set.of("title", "startTime", "endTime", "location", "reminderMinutes", "priority", "description");
    /** 11.7 取消确认单无确认阶段可改字段 */
    private static final Set<String> CALENDAR_DELETE_EDITABLE_FIELDS = Set.of();

    private static final String DEFAULT_TIME_ZONE = "Asia/Shanghai";
    private static final ZoneId DEFAULT_ZONE = ZoneId.of(DEFAULT_TIME_ZONE);
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");
    private static final String DEFAULT_PRIORITY = "MEDIUM";
    /** 虚拟会议位置不独占资源，免判会议室冲突 */
    private static final String VIRTUAL_ROOM_NAME = "线上会议";
    private static final int MAX_DESCRIPTION_LENGTH = 1000;
    /** 11.10 日历聚合 items 安全上限，超出截断并置 truncated=true */
    private static final int MAX_CALENDAR_ITEMS = 500;
    private static final DateTimeFormatter ANCHOR_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final int DEFAULT_DURATION_MINUTES = 60;
    private static final int MAX_DRAFT_ATTENDEES = 50;
    private static final int MAX_FREE_BUSY_USERS = 20;
    private static final int MAX_SCHEDULE_LIST_SPAN_DAYS = 62;
    private static final int MAX_FREE_BUSY_SPAN_DAYS = 31;
    private static final int MAX_REMINDER_MINUTES = 1440;
    private static final int MAX_ALTERNATIVES = 3;
    private static final int DRAFT_TTL_DAYS = 7;
    private static final int CONFIRMATION_TTL_HOURS = 24;
    /** 候选时间位于工作时间（请求时区的 09:00~18:00）内 */
    private static final int WORKING_START_HOUR = 9;
    private static final int WORKING_END_HOUR = 18;
    /** 候选时间搜索步长与向后搜索天数 */
    private static final int ALTERNATIVE_STEP_MINUTES = 30;
    private static final int ALTERNATIVE_SEARCH_DAYS = 7;
    /** 11.8 忙闲查询缓存 60 秒 */
    private static final long FREE_BUSY_CACHE_TTL_MS = 60_000L;
    private static final int FREE_BUSY_CACHE_MAX_ENTRIES = 512;

    private final ScheduleMapper scheduleMapper;
    private final ScheduleDraftMapper draftMapper;
    private final FeishuCalendarPort feishuCalendarPort;
    private final UserDirectoryPort userDirectoryPort;
    private final ConfirmationPort confirmationPort;
    private final AuditPort auditPort;
    private final ScheduleTextParser textParser;
    private final ObjectMapper objectMapper;
    private final MeetingMapper meetingMapper;
    private final MeetingRoomMapper meetingRoomMapper;
    private final PreferenceService preferenceService;
    private final DataScopeService dataScopeService;

    /** 11.8 忙闲结果短期缓存（按租户 + 用户列表 + 时间范围），失败结果不缓存 */
    private final Map<String, CachedBusy> freeBusyCache = new ConcurrentHashMap<>();

    // =====================================================================
    // 11.1 创建日程草稿（解析 + 冲突检测）
    // =====================================================================

    @Override
    @Transactional
    public ScheduleDraftVO createDraft(CreateScheduleDraftRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        boolean hasText = StringUtils.hasText(request.getText());
        if (!hasText && !hasAnyStructuredField(request)) {
            throw BizException.of(ErrorCode.PARAM_MISSING,
                    "text or at least one structured field is required");
        }
        String timeZoneName = StringUtils.hasText(request.getTimeZone())
                ? request.getTimeZone().trim() : DEFAULT_TIME_ZONE;
        if (timeZoneName.length() > 64) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "timeZone must be at most 64 characters");
        }
        ZoneId zone = parseZone(timeZoneName);
        OffsetDateTime now = currentTime();

        String source;
        String rawText = hasText ? request.getText().trim() : "";
        String title = null;
        OffsetDateTime startTime = null;
        OffsetDateTime endTime = null;
        String location = null;
        List<Integer> reminderMinutes = new ArrayList<>();
        List<String> parsedAttendees = List.of();

        if (hasText) {
            source = "NATURAL_LANGUAGE";
            ScheduleTextParser.ParsedSchedule parsed = textParser.parse(rawText, zone, now);
            if (parsed != null) {
                title = blankToNull(parsed.title());
                startTime = parsed.startTime();
                endTime = parsed.endTime();
                location = blankToNull(parsed.location());
                reminderMinutes = validateReminderMinutes(parsed.reminderMinutes());
                parsedAttendees = parsed.attendeeTokens() == null ? List.of() : parsed.attendeeTokens();
            }
        } else {
            source = "STRUCTURED";
        }

        // 同时提供时结构化字段覆盖解析结果
        if (request.getTitle() != null) {
            title = blankToNull(request.getTitle());
        }
        if (request.getStartTime() != null) {
            startTime = toUtc(request.getStartTime());
        }
        if (request.getEndTime() != null) {
            endTime = toUtc(request.getEndTime());
        }
        if (request.getLocation() != null) {
            location = blankToNull(request.getLocation());
        }
        if (request.getReminderMinutes() != null) {
            reminderMinutes = validateReminderMinutes(request.getReminderMinutes());
        }
        List<String> attendeeIds = normalizeAttendeeIds(request.getAttendeeUserIds());
        // 自然语言缺少结束时间：按默认时长 60 分钟补全（结构化仅给 startTime 时不补，缺 endTime 记入 missingFields）
        if (hasText && startTime != null && endTime == null) {
            endTime = startTime.plusMinutes(DEFAULT_DURATION_MINUTES);
        }
        if (startTime != null && endTime != null && !endTime.isAfter(startTime)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "endTime must be later than startTime");
        }
        String priority = normalizeRequestPriority(request.getPriority());
        String description = truncate(nullToEmpty(request.getDescription()), MAX_DESCRIPTION_LENGTH);

        List<ScheduleDraftAttendeeVO> attendees = buildDraftAttendees(tenantIdText, attendeeIds);
        // 自然语言解析出的参与人（姓名/邮箱/userId）解析为目录用户并追加；结构化 attendeeUserIds 优先、去重
        appendResolvedAttendees(attendees, tenantIdText, parsedAttendees);
        MeetingRoom selectedRoom = resolveMeetingRoom(tenantId, request.getRoomId());
        String roomId = selectedRoom == null ? "" : String.valueOf(selectedRoom.getId());
        String roomName = selectedRoom == null ? "" : selectedRoom.getName();
        if (selectedRoom != null && !StringUtils.hasText(location)) {
            location = selectedRoom.getName();
        }
        // 未指定 roomId 但地点文本与已配置会议位置同名（如自然语言解析出“会议室A”）时自动关联
        if (selectedRoom == null && StringUtils.hasText(location)) {
            MeetingRoom matched = meetingRoomMapper.selectActiveByName(tenantId, location.trim());
            if (matched != null) {
                roomId = String.valueOf(matched.getId());
                roomName = matched.getName();
            }
        }

        List<String> missingFields = computeMissingFields(title, startTime, endTime);
        List<ScheduleConflictVO> conflicts = new ArrayList<>();
        List<ScheduleAlternativeVO> alternatives = new ArrayList<>();
        if (missingFields.isEmpty()) {
            ScheduleConflictContext context = new ScheduleConflictContext(tenantId, userId, principal.name(),
                    toParticipants(attendees), roomId, roomName, null, zone, now);
            ConflictResult result = detectConflicts(context, startTime, endTime, true);
            conflicts = result.conflicts();
            alternatives = result.alternatives();
            applyAttendeeBusyFlags(attendees, result.busyUserIds());
        }
        String status = resolveDraftStatus(missingFields, conflicts);

        ScheduleDraft draft = new ScheduleDraft();
        draft.setId(SnowflakeIdGenerator.nextId());
        draft.setTenantId(tenantId);
        draft.setUserId(userId);
        draft.setSource(source);
        draft.setRawText(truncate(rawText, 500));
        draft.setTimeZone(timeZoneName);
        draft.setTitle(nullToEmpty(title));
        draft.setPriority(priority);
        draft.setDescription(description);
        draft.setStartTime(startTime);
        draft.setEndTime(endTime);
        draft.setLocation(nullToEmpty(location));
        draft.setRoomId(roomId);
        draft.setRoomName(roomName);
        draft.setAttendees(writeJson(attendees));
        draft.setReminderMinutes(writeJson(reminderMinutes));
        draft.setConflicts(writeJson(conflicts));
        draft.setAlternatives(writeJson(alternatives));
        draft.setMissingFields(writeJson(missingFields));
        draft.setStatus(status);
        draft.setVersion(0);
        OffsetDateTime persistedAt = currentTime();
        draft.setCreatedAt(persistedAt);
        draft.setUpdatedAt(persistedAt);
        draftMapper.insertDraft(draft);

        audit(principal, "schedule.draft.create", String.valueOf(draft.getId()),
                AuditOutcome.success("status=" + status + ",conflicts=" + conflicts.size()
                        + ",missingFields=" + missingFields.size() + "," + attendeeStats(attendees)));
        return toDraftVO(draft);
    }

    // =====================================================================
    // 11.2 修改日程草稿并重新检测
    // =====================================================================

    @Override
    @Transactional
    public ScheduleDraftVO updateDraft(String draftId, UpdateScheduleDraftRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (request.getVersion() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "version is required");
        }
        long id = parseId(draftId, "draftId");
        ScheduleDraft draft = draftMapper.selectActive(tenantId, id);
        if (draft == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "schedule draft not found: " + draftId);
        }
        if (draft.getUserId() == null || draft.getUserId() != userId) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "only draft creator can modify draft: " + draftId);
        }
        OffsetDateTime now = currentTime();
        if (isDraftExpired(draft, now)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "schedule draft expired: " + draftId);
        }
        int currentVersion = draft.getVersion() == null ? 0 : draft.getVersion();
        int expectedVersion = request.getVersion();
        if (expectedVersion != currentVersion) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "draft was modified concurrently, please reload: " + draftId
                            + " (request " + expectedVersion + ", current " + currentVersion + ")");
        }
        String timeZoneName = StringUtils.hasText(draft.getTimeZone())
                ? draft.getTimeZone().trim() : DEFAULT_TIME_ZONE;
        ZoneId zone = parseZone(timeZoneName);

        String title = draft.getTitle();
        String priority = normalizePriority(draft.getPriority());
        String description = nullToEmpty(draft.getDescription());
        OffsetDateTime startTime = draft.getStartTime();
        OffsetDateTime endTime = draft.getEndTime();
        String location = draft.getLocation();
        String roomId = draft.getRoomId();
        String roomName = draft.getRoomName();
        List<Integer> reminderMinutes = parseIntList(draft.getReminderMinutes());
        List<ScheduleDraftAttendeeVO> attendees = parseDraftAttendees(draft.getAttendees());

        if (request.isTitleSet()) {
            title = blankToNull(request.getTitle());
        }
        if (request.isPrioritySet()) {
            priority = normalizeRequestPriority(request.getPriority());
        }
        if (request.isDescriptionSet()) {
            description = truncate(nullToEmpty(request.getDescription()), MAX_DESCRIPTION_LENGTH);
        }
        if (request.isStartTimeSet()) {
            startTime = toUtc(request.getStartTime());
        }
        if (request.isEndTimeSet()) {
            endTime = toUtc(request.getEndTime());
        }
        if (request.isRoomIdSet()) {
            MeetingRoom room = resolveMeetingRoom(tenantId, request.getRoomId());
            if (room != null) {
                roomId = String.valueOf(room.getId());
                roomName = room.getName();
                if (!request.isLocationSet() || !StringUtils.hasText(request.getLocation())) {
                    location = room.getName();
                }
            } else {
                roomId = "";
                roomName = "";
            }
        }
        if (request.isLocationSet()) {
            location = blankToNull(request.getLocation());
            if (!request.isRoomIdSet() || !StringUtils.hasText(request.getRoomId())) {
                MeetingRoom matched = StringUtils.hasText(location)
                        ? meetingRoomMapper.selectActiveByName(tenantId, location.trim()) : null;
                roomId = matched == null ? "" : String.valueOf(matched.getId());
                roomName = matched == null ? "" : matched.getName();
            }
        }
        if (request.isReminderMinutesSet()) {
            reminderMinutes = validateReminderMinutes(request.getReminderMinutes());
        }
        if (request.isAttendeeUserIdsSet()) {
            attendees = buildDraftAttendees(tenantIdText, normalizeAttendeeIds(request.getAttendeeUserIds()));
        }
        if (startTime != null && endTime != null && !endTime.isAfter(startTime)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "endTime must be later than startTime");
        }

        List<String> missingFields = computeMissingFields(title, startTime, endTime);
        List<ScheduleConflictVO> conflicts = new ArrayList<>();
        List<ScheduleAlternativeVO> alternatives = new ArrayList<>();
        for (ScheduleDraftAttendeeVO attendee : attendees) {
            attendee.setBusyFlag(false);
        }
        if (missingFields.isEmpty()) {
            ScheduleConflictContext context = new ScheduleConflictContext(tenantId, userId, principal.name(),
                    toParticipants(attendees), roomId, roomName, null, zone, now);
            ConflictResult result = detectConflicts(context, startTime, endTime, true);
            conflicts = result.conflicts();
            alternatives = result.alternatives();
            applyAttendeeBusyFlags(attendees, result.busyUserIds());
        }
        String status = resolveDraftStatus(missingFields, conflicts);

        draft.setTitle(nullToEmpty(title));
        draft.setPriority(priority);
        draft.setDescription(description);
        draft.setStartTime(startTime);
        draft.setEndTime(endTime);
        draft.setLocation(nullToEmpty(location));
        draft.setRoomId(nullToEmpty(roomId));
        draft.setRoomName(nullToEmpty(roomName));
        draft.setAttendees(writeJson(attendees));
        draft.setReminderMinutes(writeJson(reminderMinutes));
        draft.setConflicts(writeJson(conflicts));
        draft.setAlternatives(writeJson(alternatives));
        draft.setMissingFields(writeJson(missingFields));
        draft.setStatus(status);
        draft.setUpdatedAt(now);
        draft.setVersion(currentVersion + 1);

        int updated = draftMapper.updateWithVersion(draft, expectedVersion);
        if (updated == 0) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "draft was modified concurrently, please reload: " + draftId);
        }

        audit(principal, "schedule.draft.update", String.valueOf(draft.getId()),
                AuditOutcome.success("status=" + status + ",version=" + draft.getVersion()
                        + ",conflicts=" + conflicts.size() + "," + attendeeStats(attendees)));
        return toDraftVO(draft);
    }

    // =====================================================================
    // 11.3 从草稿创建日程（两步确认 202，仅创建确认单）
    // =====================================================================

    @Override
    @Transactional
    public ConfirmationRefVO submitCreate(CreateScheduleRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (!StringUtils.hasText(request.getDraftId())) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "draftId is required");
        }
        long draftId = parseId(request.getDraftId(), "draftId");
        // 串行化同一草稿的并发提交，避免不同幂等键同时通过下方的“复用待确认单”检查
        draftMapper.lockActive(tenantId, draftId);
        ScheduleDraft draft = draftMapper.selectActive(tenantId, draftId);
        if (draft == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "schedule draft not found: " + request.getDraftId());
        }
        if (draft.getUserId() == null || draft.getUserId() != userId) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                    "only draft creator can submit draft: " + request.getDraftId());
        }
        OffsetDateTime now = currentTime();
        if (isDraftExpired(draft, now)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "schedule draft expired: " + request.getDraftId());
        }
        if (!"READY".equals(draft.getStatus())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "schedule draft is not READY: status=" + draft.getStatus(),
                    "请先解决时间冲突或补齐必填信息");
        }
        if (draft.getStartTime() == null || draft.getEndTime() == null) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "schedule draft is missing startTime/endTime",
                    "请先解决时间冲突或补齐必填信息");
        }

        // 同一草稿已有未结束（PENDING/EXECUTING 且未过期）的 CALENDAR_CREATE 确认单时直接复用，
        // 不同 Idempotency-Key 重复提交也不会生成第二张确认单
        ConfirmationPort.ExistingConfirmation active = confirmationPort.findActive(tenantIdText,
                ConfirmationConfirmationType.CALENDAR_CREATE, String.valueOf(userId),
                "draftId", String.valueOf(draft.getId())).orElse(null);
        if (active != null) {
            audit(principal, "schedule.create.submit", String.valueOf(draft.getId()),
                    AuditOutcome.success("confirmationId=" + active.confirmationId() + ",reused=true"));
            return toConfirmationRef(new ConfirmationPort.CreatedConfirmation(active.confirmationId(),
                    active.status(), active.expiresAt()), active.expiresAt());
        }

        List<ScheduleDraftAttendeeVO> attendees = parseDraftAttendees(draft.getAttendees());
        List<String> attendeeUserIds = new ArrayList<>();
        for (ScheduleDraftAttendeeVO attendee : attendees) {
            if (StringUtils.hasText(attendee.getUserId())) {
                attendeeUserIds.add(attendee.getUserId().trim());
            }
        }
        List<Integer> reminderMinutes = parseIntList(draft.getReminderMinutes());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", String.valueOf(draft.getId()));
        payload.put("title", nullToEmpty(draft.getTitle()));
        payload.put("priority", normalizePriority(draft.getPriority()));
        payload.put("description", truncate(nullToEmpty(draft.getDescription()), MAX_DESCRIPTION_LENGTH));
        payload.put("startTime", TimeFormat.gmt(draft.getStartTime()));
        payload.put("endTime", TimeFormat.gmt(draft.getEndTime()));
        payload.put("location", nullToEmpty(draft.getLocation()));
        payload.put("roomId", nullToEmpty(draft.getRoomId()));
        payload.put("roomName", nullToEmpty(draft.getRoomName()));
        payload.put("attendeeUserIds", attendeeUserIds);
        payload.put("reminderMinutes", reminderMinutes);

        String titleText = truncate("创建日程：" + nullToEmpty(draft.getTitle()), 128);
        String summaryText = truncate("将通过飞书日历创建日程《" + nullToEmpty(draft.getTitle())
                + "》，并邀请 " + attendeeUserIds.size() + " 位参会人", 300);
        OffsetDateTime expiresAt = now.plusHours(CONFIRMATION_TTL_HOURS);

        ConfirmationPort.CreatedConfirmation created = confirmationPort.create(
                new ConfirmationPort.CreateConfirmationCommand(
                        tenantIdText, String.valueOf(userId),
                        ConfirmationConfirmationType.CALENDAR_CREATE,
                        titleText, summaryText, ConfirmationRiskLevel.MEDIUM,
                        payload, CALENDAR_CREATE_EDITABLE_FIELDS, expiresAt, null, null));
        if (created == null || !StringUtils.hasText(created.confirmationId())) {
            throw BizException.internal("confirmation service returned empty confirmationId");
        }

        audit(principal, "schedule.create.submit", String.valueOf(draft.getId()),
                AuditOutcome.success("confirmationId=" + created.confirmationId()));
        return toConfirmationRef(created, expiresAt);
    }

    // =====================================================================
    // 11.4 日程列表（仅当前用户可见：本人组织或本人参会）
    // =====================================================================

    @Override
    public PageResult<ScheduleVO> list(ScheduleListQuery query) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        if (query == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "query parameters are required");
        }
        if (query.getStartTime() == null || query.getEndTime() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "startTime and endTime are required");
        }
        OffsetDateTime rangeStart = toUtc(query.getStartTime());
        OffsetDateTime rangeEnd = toUtc(query.getEndTime());
        if (!rangeEnd.isAfter(rangeStart)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "endTime must be later than startTime");
        }
        if (Duration.between(rangeStart, rangeEnd).compareTo(Duration.ofDays(MAX_SCHEDULE_LIST_SPAN_DAYS)) > 0) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "time range must not exceed " + MAX_SCHEDULE_LIST_SPAN_DAYS + " days");
        }
        int pageSize = query.resolvedPageSize();
        boolean asc = query.isAsc();
        query.requireAllowedSortBy(SCHEDULE_SORT_FIELDS);

        String userIdText = String.valueOf(userId);
        boolean allScope = dataScopeService.isAllScope(principal);
        ScheduleListCondition condition = new ScheduleListCondition(tenantId, userId, userIdText, allScope,
                rangeStart, rangeEnd, asc, 0, 0L);
        long total = scheduleMapper.countVisible(condition);
        if (total <= 0) {
            return PageResult.of(List.of(), 0, query);
        }
        int pageNum = query.clampPageNum(total);
        long offset = (long) (pageNum - 1) * pageSize;
        List<Schedule> rows = scheduleMapper.selectVisiblePage(condition.withPage(pageSize, offset));
        List<ScheduleVO> list = new ArrayList<>();
        if (rows != null) {
            for (Schedule schedule : rows) {
                if (schedule != null) {
                    list.add(toScheduleVO(schedule));
                }
            }
        }
        return PageResult.of(list, total, pageNum, pageSize);
    }

    // =====================================================================
    // 11.5 日程详情
    // =====================================================================

    @Override
    public ScheduleVO detail(String scheduleId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        Schedule schedule = requireSchedule(tenantId, scheduleId);
        if (!canView(schedule, userId, dataScopeService.isAllScope(principal))) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "no access to schedule: " + scheduleId);
        }
        ScheduleVO vo = toScheduleVO(schedule);
        // 11.5 详情反查关联会议（列表/日历不额外查询，保持 ""）
        Long relatedMeetingId = meetingMapper.selectLatestIdByRelatedScheduleId(tenantId, schedule.getId());
        vo.setRelatedMeetingId(relatedMeetingId == null ? "" : String.valueOf(relatedMeetingId));
        return vo;
    }

    // =====================================================================
    // 11.6 修改日程（两步确认 202，先重检冲突并带入确认单）
    // =====================================================================

    @Override
    @Transactional
    public ConfirmationRefVO update(String scheduleId, UpdateScheduleRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (request.getVersion() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "version is required");
        }
        Schedule schedule = requireSchedule(tenantId, scheduleId);
        if (!canManage(schedule, userId, principal)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                    "only organizer or tenant admin can modify schedule: " + scheduleId);
        }
        if ("CANCELLED".equals(schedule.getStatus())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "schedule is cancelled: " + scheduleId);
        }
        int currentVersion = schedule.getVersion() == null ? 0 : schedule.getVersion();
        int expectedVersion = request.getVersion();
        if (expectedVersion != currentVersion) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "schedule version mismatch: request " + expectedVersion + ", current " + currentVersion);
        }
        OffsetDateTime now = currentTime();

        String title = nullToEmpty(schedule.getTitle());
        String priority = normalizePriority(schedule.getPriority());
        String description = nullToEmpty(schedule.getDescription());
        OffsetDateTime startTime = schedule.getStartTime();
        OffsetDateTime endTime = schedule.getEndTime();
        String location = nullToEmpty(schedule.getLocation());
        String roomId = nullToEmpty(schedule.getRoomId());
        String roomName = nullToEmpty(schedule.getRoomName());
        List<Integer> reminderMinutes = parseIntList(schedule.getReminderMinutes());
        List<ScheduleAttendeeVO> attendees = parseScheduleAttendees(schedule.getAttendees());
        List<String> existingIds = extractAttendeeIds(attendees);

        if (request.isTitleSet()) {
            title = nullToEmpty(request.getTitle()).trim();
        }
        if (request.isPrioritySet()) {
            priority = normalizeRequestPriority(request.getPriority());
        }
        if (request.isDescriptionSet()) {
            description = truncate(nullToEmpty(request.getDescription()), MAX_DESCRIPTION_LENGTH);
        }
        if (request.isStartTimeSet()) {
            if (request.getStartTime() == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "startTime cannot be null");
            }
            startTime = toUtc(request.getStartTime());
        }
        if (request.isEndTimeSet()) {
            if (request.getEndTime() == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "endTime cannot be null");
            }
            endTime = toUtc(request.getEndTime());
        }
        if (request.isLocationSet()) {
            location = nullToEmpty(request.getLocation()).trim();
            // 地点与会议位置字典同名时自动关联 roomId/roomName，否则清空房间关联
            MeetingRoom matched = StringUtils.hasText(location)
                    ? meetingRoomMapper.selectActiveByName(tenantId, location) : null;
            roomId = matched == null ? "" : String.valueOf(matched.getId());
            roomName = matched == null ? "" : matched.getName();
        }
        if (request.isReminderMinutesSet()) {
            reminderMinutes = validateReminderMinutes(request.getReminderMinutes());
        }
        List<String> attendeeIds = existingIds;
        if (request.isAttendeeUserIdsSet()) {
            attendeeIds = normalizeAttendeeIds(request.getAttendeeUserIds());
            attendees = rebuildScheduleAttendees(tenantIdText, attendeeIds, attendees);
        }
        if (startTime == null || endTime == null || !endTime.isAfter(startTime)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "endTime must be later than startTime");
        }

        String organizerName = nullToEmpty(schedule.getOrganizerName());
        ConflictResult conflictResult = detectConflicts(
                new ScheduleConflictContext(tenantId, userId, principal.name(),
                        toParticipantsFromSchedule(attendees), roomId, roomName, schedule.getId(), DEFAULT_ZONE, now),
                startTime, endTime, false);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", String.valueOf(schedule.getId()));
        payload.put("version", currentVersion);
        payload.put("title", title);
        payload.put("priority", priority);
        payload.put("description", description);
        payload.put("startTime", TimeFormat.gmt(startTime));
        payload.put("endTime", TimeFormat.gmt(endTime));
        payload.put("location", location);
        payload.put("roomId", roomId);
        payload.put("roomName", roomName);
        payload.put("attendeeUserIds", attendeeIds);
        payload.put("attendees", attendees);
        payload.put("reminderMinutes", reminderMinutes);
        payload.put("externalEventId", nullToEmpty(schedule.getExternalEventId()));
        payload.put("conflicts", conflictResult.conflicts());

        String titleText = truncate("修改日程：" + title, 128);
        StringBuilder summaryBuilder = new StringBuilder("将通过飞书日历修改日程《").append(title).append("》");
        if (!conflictResult.conflicts().isEmpty()) {
            summaryBuilder.append("（重新检测到 ").append(conflictResult.conflicts().size())
                    .append(" 项冲突，请确认是否继续）");
        }
        String summaryText = truncate(summaryBuilder.toString(), 300);
        OffsetDateTime expiresAt = now.plusHours(CONFIRMATION_TTL_HOURS);

        ConfirmationPort.CreatedConfirmation created = confirmationPort.create(
                new ConfirmationPort.CreateConfirmationCommand(
                        tenantIdText, String.valueOf(userId),
                        ConfirmationConfirmationType.CALENDAR_UPDATE,
                        titleText, summaryText, ConfirmationRiskLevel.MEDIUM,
                        payload, CALENDAR_UPDATE_EDITABLE_FIELDS, expiresAt, null, null));
        if (created == null || !StringUtils.hasText(created.confirmationId())) {
            throw BizException.internal("confirmation service returned empty confirmationId");
        }

        audit(principal, "schedule.update.submit", String.valueOf(schedule.getId()),
                AuditOutcome.success("confirmationId=" + created.confirmationId() + ",organizer=" + organizerName
                        + ",conflicts=" + conflictResult.conflicts().size()));
        ConfirmationRefVO vo = toConfirmationRef(created, expiresAt);
        vo.setConflicts(conflictResult.conflicts().stream().map(ScheduleConflictVO::getDescription).toList());
        return vo;
    }

    // =====================================================================
    // 11.7 取消日程（两步确认 202，创建 CALENDAR_DELETE 确认单）
    // =====================================================================

    @Override
    @Transactional
    public ConfirmationRefVO cancel(String scheduleId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        Schedule schedule = requireSchedule(tenantId, scheduleId);
        if (!canManage(schedule, userId, principal)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                    "only organizer or tenant admin can cancel schedule: " + scheduleId);
        }
        if ("CANCELLED".equals(schedule.getStatus())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "schedule already cancelled: " + scheduleId);
        }
        OffsetDateTime now = currentTime();
        List<ScheduleAttendeeVO> attendees = parseScheduleAttendees(schedule.getAttendees());
        List<String> attendeeIds = extractAttendeeIds(attendees);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", String.valueOf(schedule.getId()));
        payload.put("version", schedule.getVersion() == null ? 0 : schedule.getVersion());
        payload.put("title", nullToEmpty(schedule.getTitle()));
        payload.put("startTime", TimeFormat.gmt(schedule.getStartTime()));
        payload.put("endTime", TimeFormat.gmt(schedule.getEndTime()));
        payload.put("location", nullToEmpty(schedule.getLocation()));
        payload.put("roomId", nullToEmpty(schedule.getRoomId()));
        payload.put("roomName", nullToEmpty(schedule.getRoomName()));
        payload.put("attendeeUserIds", attendeeIds);
        payload.put("reminderMinutes", parseIntList(schedule.getReminderMinutes()));
        payload.put("externalEventId", nullToEmpty(schedule.getExternalEventId()));

        String titleText = truncate("取消日程：" + nullToEmpty(schedule.getTitle()), 128);
        String summaryText = truncate("将取消日程《" + nullToEmpty(schedule.getTitle())
                + "》并同步到飞书日历", 300);
        OffsetDateTime expiresAt = now.plusHours(CONFIRMATION_TTL_HOURS);

        ConfirmationPort.CreatedConfirmation created = confirmationPort.create(
                new ConfirmationPort.CreateConfirmationCommand(
                        tenantIdText, String.valueOf(userId),
                        ConfirmationConfirmationType.CALENDAR_DELETE,
                        titleText, summaryText, ConfirmationRiskLevel.HIGH,
                        payload, CALENDAR_DELETE_EDITABLE_FIELDS, expiresAt, null, null));
        if (created == null || !StringUtils.hasText(created.confirmationId())) {
            throw BizException.internal("confirmation service returned empty confirmationId");
        }

        audit(principal, "schedule.cancel.submit", String.valueOf(schedule.getId()),
                AuditOutcome.success("confirmationId=" + created.confirmationId()));
        return toConfirmationRef(created, expiresAt);
    }

    // =====================================================================
    // 11.13 删除日程（详情页删除：物理删除本地记录，已同步飞书的先删除外部事件）
    // =====================================================================

    @Override
    @Transactional
    public void deleteSchedule(String scheduleId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        Schedule schedule = requireSchedule(tenantId, scheduleId);
        if (!canManage(schedule, userId, principal)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                    "only organizer or tenant admin can delete schedule: " + scheduleId);
        }
        String eventId = nullToEmpty(schedule.getExternalEventId());
        if (StringUtils.hasText(eventId)) {
            FeishuCalendarPort.DeletedEvent deleted;
            try {
                deleted = feishuCalendarPort.deleteEvent(eventId,
                        "schedule-delete-" + schedule.getId() + "-" + (schedule.getVersion() == null ? 0 : schedule.getVersion()));
            } catch (BizException e) {
                throw BizException.of(ErrorCode.FEISHU_API_ERROR,
                        e.getMessage() == null ? "feishu calendar deleteEvent failed" : e.getMessage());
            }
            if (deleted == null || !deleted.cancelledFlag()) {
                throw BizException.of(ErrorCode.FEISHU_API_ERROR, "feishu calendar deleteEvent did not apply");
            }
        }
        scheduleMapper.deleteByIdAndTenant(schedule.getId(), tenantId);
        audit(principal, "schedule.delete", String.valueOf(schedule.getId()),
                AuditOutcome.success("externalEventId=" + eventId));
    }

    // =====================================================================
    // 11.8 忙闲查询（只返回占用时段；飞书日历忙闲接口，缓存 60 秒）
    // =====================================================================

    @Override
    public FreeBusyVO freeBusy(FreeBusyQuery query) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        if (query == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "query parameters are required");
        }
        if (query.getUserIds() == null || query.getUserIds().isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "userIds is required");
        }
        List<String> userIds = normalizeUserIds(query.getUserIds(), "userIds", MAX_FREE_BUSY_USERS);
        if (query.getStartTime() == null || query.getEndTime() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "startTime and endTime are required");
        }
        OffsetDateTime startTime = toUtc(query.getStartTime());
        OffsetDateTime endTime = toUtc(query.getEndTime());
        if (!endTime.isAfter(startTime)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "endTime must be later than startTime");
        }
        if (Duration.between(startTime, endTime).compareTo(Duration.ofDays(MAX_FREE_BUSY_SPAN_DAYS)) > 0) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "time range must not exceed " + MAX_FREE_BUSY_SPAN_DAYS + " days");
        }

        String tenantIdText = String.valueOf(tenantId);
        Map<String, UserDirectoryPort.UserInfo> userMap = new HashMap<>();
        List<UserDirectoryPort.UserInfo> foundUsers = userDirectoryPort.findByIds(tenantIdText, userIds);
        if (foundUsers != null) {
            for (UserDirectoryPort.UserInfo user : foundUsers) {
                if (user != null && StringUtils.hasText(user.userId())) {
                    userMap.put(user.userId(), user);
                }
            }
        }

        List<String> queryableIds = new ArrayList<>();
        for (String userId : userIds) {
            if (userMap.containsKey(userId)) {
                queryableIds.add(userId);
            }
        }
        Map<String, List<FeishuCalendarPort.BusyRange>> busyMap = null;
        boolean queryFailed = false;
        if (!queryableIds.isEmpty()) {
            try {
                busyMap = fetchFeishuBusyCached(tenantId, queryableIds, startTime, endTime);
            } catch (Exception e) {
                queryFailed = true;
                log.warn("feishu calendar freebusy failed for {} users: {}", queryableIds.size(), e.getMessage());
            }
        }

        FreeBusyVO vo = new FreeBusyVO();
        vo.setTimeZone("GMT");
        List<FreeBusyUserVO> users = new ArrayList<>();
        for (String userId : userIds) {
            FreeBusyUserVO userVO = new FreeBusyUserVO();
            userVO.setUserId(userId);
            UserDirectoryPort.UserInfo user = userMap.get(userId);
            if (user == null) {
                // 不在当前租户目录内：无权限查看其忙闲
                userVO.setUserName("");
                userVO.setQueryStatus("NO_PERMISSION");
                userVO.setBusy(new ArrayList<>());
                users.add(userVO);
                continue;
            }
            userVO.setUserName(nullToEmpty(user.name()));
            if (queryFailed) {
                userVO.setQueryStatus("FAILED");
                userVO.setBusy(new ArrayList<>());
                users.add(userVO);
                continue;
            }
            List<BusySlotVO> slots = new ArrayList<>();
            List<FeishuCalendarPort.BusyRange> ranges = busyMap == null ? null : busyMap.get(userId);
            if (ranges != null) {
                List<FeishuCalendarPort.BusyRange> valid = new ArrayList<>();
                for (FeishuCalendarPort.BusyRange range : ranges) {
                    if (range != null && range.startTime() != null && range.endTime() != null
                            && range.endTime().isAfter(range.startTime())) {
                        valid.add(range);
                    }
                }
                valid.sort(Comparator.comparing(FeishuCalendarPort.BusyRange::startTime));
                for (FeishuCalendarPort.BusyRange range : valid) {
                    BusySlotVO slot = new BusySlotVO();
                    slot.setStartTime(TimeFormat.gmt(range.startTime()));
                    slot.setEndTime(TimeFormat.gmt(range.endTime()));
                    slots.add(slot);
                }
            }
            userVO.setQueryStatus("OK");
            userVO.setBusy(slots);
            users.add(userVO);
        }
        vo.setUsers(users);
        return vo;
    }

    // =====================================================================
    // 11.9 会议室可用性（V1.0 未接入会议室数据源：UNAVAILABLE + rooms=[]）
    // =====================================================================

    @Override
    public RoomAvailabilityVO roomAvailability(RoomAvailabilityQuery query) {
        AuthContext.require();
        if (query == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "query parameters are required");
        }
        if (query.getStartTime() == null || query.getEndTime() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "startTime and endTime are required");
        }
        if (!query.getEndTime().isAfter(query.getStartTime())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "endTime must be later than startTime");
        }
        // V1.0 默认不接入会议室数据源（API-Q6）：返回 UNAVAILABLE 空列表，前端隐藏会议室选择但不阻塞创建日程
        RoomAvailabilityVO vo = new RoomAvailabilityVO();
        vo.setSourceStatus("UNAVAILABLE");
        vo.setRooms(new ArrayList<MeetingRoomVO>());
        return vo;
    }

    // =====================================================================
    // 11.11 / 11.12 会议位置字典（创建/编辑日程下拉 + 新增）
    // =====================================================================

    @Override
    public List<MeetingRoomVO> listMeetingRooms() {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        List<MeetingRoom> rooms = meetingRoomMapper.selectActiveByTenant(tenantId);
        List<MeetingRoomVO> result = new ArrayList<>();
        if (rooms != null) {
            for (MeetingRoom room : rooms) {
                if (room != null) {
                    result.add(toMeetingRoomVO(room));
                }
            }
        }
        return result;
    }

    @Override
    @Transactional
    public MeetingRoomVO createMeetingRoom(CreateMeetingRoomRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        if (request == null || !StringUtils.hasText(request.getName())) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "name is required");
        }
        String name = request.getName().trim();
        if (name.length() > 100) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "name must be at most 100 characters");
        }
        MeetingRoom existing = meetingRoomMapper.selectByName(tenantId, name);
        if (existing != null) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "meeting room already exists: " + name, "会议位置已存在");
        }
        OffsetDateTime now = currentTime();
        MeetingRoom room = new MeetingRoom();
        room.setId(SnowflakeIdGenerator.nextId());
        room.setTenantId(tenantId);
        room.setName(name);
        room.setStatus("ACTIVE");
        room.setCreatedAt(now);
        room.setUpdatedAt(now);
        meetingRoomMapper.insertRoom(room);
        audit(principal, "schedule.meeting_room.create", String.valueOf(room.getId()),
                AuditOutcome.success("name=" + name));
        return toMeetingRoomVO(room);
    }

    /** 解析并校验请求中的 roomId：空返回 null；非法/不存在/已停用抛 A0402 */
    private MeetingRoom resolveMeetingRoom(long tenantId, String roomIdRaw) {
        String text = nullToEmpty(roomIdRaw).trim();
        if (!StringUtils.hasText(text)) {
            return null;
        }
        long roomId;
        try {
            roomId = Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "invalid roomId: " + roomIdRaw);
        }
        MeetingRoom room = meetingRoomMapper.selectActiveById(tenantId, roomId);
        if (room == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "meeting room not found: " + roomIdRaw);
        }
        return room;
    }

    private MeetingRoomVO toMeetingRoomVO(MeetingRoom room) {
        MeetingRoomVO vo = new MeetingRoomVO();
        vo.setRoomId(String.valueOf(room.getId()));
        vo.setName(nullToEmpty(room.getName()));
        vo.setCapacity(0);
        vo.setLocation("");
        vo.setAvailableFlag(true);
        vo.setBusy(new ArrayList<>());
        return vo;
    }

    // =====================================================================
    // 11.10 日历聚合（周 / 月 / 年）
    // =====================================================================

    @Override
    public ScheduleCalendarVO calendar(String viewRaw, String anchorDateRaw, String timeZoneRaw) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String userIdText = String.valueOf(userId);

        String view = StringUtils.hasText(viewRaw) ? viewRaw.trim().toUpperCase(Locale.ROOT) : "WEEK";
        if (!"WEEK".equals(view) && !"MONTH".equals(view) && !"YEAR".equals(view)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "view must be WEEK, MONTH or YEAR");
        }
        String timeZoneName = StringUtils.hasText(timeZoneRaw) ? timeZoneRaw.trim() : resolveUserTimeZone();
        if (timeZoneName.length() > 64) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "invalid timeZone: " + timeZoneName);
        }
        ZoneId zone = parseZone(timeZoneName);

        LocalDate anchor;
        if (StringUtils.hasText(anchorDateRaw)) {
            try {
                anchor = LocalDate.parse(anchorDateRaw.trim(), ANCHOR_DATE_FORMAT);
            } catch (DateTimeParseException e) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "anchorDate must match yyyy-MM-dd: " + anchorDateRaw);
            }
        } else {
            anchor = currentTime().atZoneSameInstant(zone).toLocalDate();
        }

        LocalDate localStart;
        LocalDate localEndExclusive;
        if ("WEEK".equals(view)) {
            localStart = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            localEndExclusive = localStart.plusWeeks(1);
        } else if ("MONTH".equals(view)) {
            LocalDate firstDay = anchor.withDayOfMonth(1);
            LocalDate lastDay = anchor.with(TemporalAdjusters.lastDayOfMonth());
            localStart = firstDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            localEndExclusive = lastDay.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).plusDays(1);
        } else {
            localStart = LocalDate.of(anchor.getYear(), 1, 1);
            localEndExclusive = localStart.plusYears(1);
        }
        OffsetDateTime rangeStart = localStart.atStartOfDay(zone).toOffsetDateTime()
                .withOffsetSameInstant(ZoneOffset.UTC);
        OffsetDateTime rangeEnd = localEndExclusive.atStartOfDay(zone).toOffsetDateTime()
                .withOffsetSameInstant(ZoneOffset.UTC);

        boolean allScope = dataScopeService.isAllScope(principal);
        ScheduleCalendarCondition countQuery = new ScheduleCalendarCondition(tenantId, userId, userIdText, allScope,
                rangeStart, rangeEnd, 0);
        List<OffsetDateTime> startTimes = scheduleMapper.selectCalendarStartTimes(countQuery);
        if (startTimes == null) {
            startTimes = List.of();
        }
        int total = startTimes.size();

        ScheduleCalendarVO vo = new ScheduleCalendarVO();
        vo.setView(view);
        vo.setTimeZone(timeZoneName);
        vo.setAnchorDate(anchor.format(ANCHOR_DATE_FORMAT));
        vo.setRangeStart(TimeFormat.gmt(rangeStart));
        vo.setRangeEnd(TimeFormat.gmt(rangeEnd));
        vo.setTotal(total);

        Map<String, Integer> dailyCounts = new TreeMap<>();
        Map<String, Integer> monthlyCounts = new LinkedHashMap<>();
        if ("YEAR".equals(view)) {
            for (int month = 1; month <= 12; month++) {
                monthlyCounts.put(String.format("%02d", month), 0);
            }
        }
        for (OffsetDateTime startTime : startTimes) {
            if (startTime == null) {
                continue;
            }
            LocalDate localDate = startTime.atZoneSameInstant(zone).toLocalDate();
            dailyCounts.merge(localDate.format(ANCHOR_DATE_FORMAT), 1, Integer::sum);
            if ("YEAR".equals(view)) {
                monthlyCounts.merge(String.format("%02d", localDate.getMonthValue()), 1, Integer::sum);
            }
        }
        vo.setDailyCounts(dailyCounts);
        if ("YEAR".equals(view)) {
            // 年视图仅返回统计下钻，不加载日程明细
            vo.setMonthlyCounts(monthlyCounts);
            vo.setTruncated(false);
            vo.setItems(new ArrayList<>());
            return vo;
        }

        boolean truncated = total > MAX_CALENDAR_ITEMS;
        vo.setTruncated(truncated);
        List<CalendarScheduleItemVO> items = new ArrayList<>();
        if (total > 0) {
            ScheduleCalendarCondition itemQuery = new ScheduleCalendarCondition(tenantId, userId, userIdText, allScope,
                    rangeStart, rangeEnd, MAX_CALENDAR_ITEMS);
            List<Schedule> rows = scheduleMapper.selectCalendarItems(itemQuery);
            if (rows != null) {
                for (Schedule schedule : rows) {
                    if (schedule != null) {
                        items.add(toCalendarItemVO(schedule, userId));
                    }
                }
            }
        }
        vo.setItems(items);
        return vo;
    }

    private CalendarScheduleItemVO toCalendarItemVO(Schedule schedule, long currentUserId) {
        CalendarScheduleItemVO item = new CalendarScheduleItemVO();
        item.setScheduleId(String.valueOf(schedule.getId()));
        item.setTitle(nullToEmpty(schedule.getTitle()));
        item.setStartTime(TimeFormat.gmt(schedule.getStartTime()));
        item.setEndTime(TimeFormat.gmt(schedule.getEndTime()));
        item.setPriority(normalizePriority(schedule.getPriority()));
        item.setStatus(StringUtils.hasText(schedule.getStatus()) ? schedule.getStatus() : "ACTIVE");
        item.setOrganizerName(nullToEmpty(schedule.getOrganizerName()));
        item.setLocation(nullToEmpty(schedule.getLocation()));
        item.setRoomName(nullToEmpty(schedule.getRoomName()));
        item.setSource(StringUtils.hasText(schedule.getSource()) ? schedule.getSource() : "PLATFORM");
        item.setSyncStatus(StringUtils.hasText(schedule.getSyncStatus()) ? schedule.getSyncStatus() : "PENDING_CONFIRM");
        List<ScheduleAttendeeVO> attendees = parseScheduleAttendees(schedule.getAttendees());
        item.setAttendeeCount(attendees.size());
        String currentUserIdText = String.valueOf(currentUserId);
        String inviteStatus = "";
        int unconfirmedCount = 0;
        for (ScheduleAttendeeVO attendee : attendees) {
            if (attendee == null) {
                continue;
            }
            String status = nullToEmpty(attendee.getStatus()).trim().toUpperCase(Locale.ROOT);
            if (currentUserIdText.equals(nullToEmpty(attendee.getUserId()).trim())) {
                inviteStatus = status;
            }
            if (!"ACCEPTED".equals(status) && !"DECLINED".equals(status)) {
                unconfirmedCount++;
            }
        }
        item.setInviteStatus(inviteStatus);
        item.setUnconfirmedCount(unconfirmedCount);
        return item;
    }

    /** 未指定 timeZone 时取用户偏好时区，读取失败回落 Asia/Shanghai。 */
    private String resolveUserTimeZone() {
        try {
            if (preferenceService != null) {
                var preferences = preferenceService.get();
                if (preferences != null && StringUtils.hasText(preferences.timeZone())) {
                    return preferences.timeZone().trim();
                }
            }
        } catch (Exception e) {
            log.warn("failed to resolve user time zone preference, fallback to {}", DEFAULT_TIME_ZONE);
        }
        return DEFAULT_TIME_ZONE;
    }

    // =====================================================================
    // 冲突检测与候选时间
    // =====================================================================

    /**
     * 冲突检测：合并飞书日历忙闲（失败静默降级）与平台内部 schedule 占用，按用户截断到 [startTime, endTime]。
     *
     * @param context             冲突检测上下文（租户、组织者、参会人、排除日程、时区、当前时间）
     * @param computeAlternatives 是否计算候选时间（草稿 11.1/11.2 需要，11.6 确认单只需冲突提示）
     */
    private ConflictResult detectConflicts(ScheduleConflictContext context, OffsetDateTime startTime,
                                           OffsetDateTime endTime, boolean computeAlternatives) {
        String ownerIdText = context.ownerIdText();
        List<Participant> attendeeList = context.attendees();
        List<String> participantIds = context.participantIds();

        Map<String, List<BusyInterval>> busyMap = new HashMap<>();
        addFeishuBusy(busyMap, queryFeishuBusyQuietly(participantIds, startTime, endTime));
        addInternalBusy(busyMap, context, startTime, endTime);

        Map<String, List<BusyInterval>> mergedWindow = new HashMap<>();
        for (String participantId : participantIds) {
            mergedWindow.put(participantId, mergeClamped(busyMap.get(participantId), startTime, endTime));
        }

        List<ScheduleConflictVO> conflicts = new ArrayList<>();
        Set<String> busyUserIds = new HashSet<>();
        // 实际负责人冲突：TIME_OVERLAP（明确说明是哪位成员、哪条日程）
        List<BusyInterval> organizerBusy = mergedWindow.getOrDefault(ownerIdText, List.of());
        if (!organizerBusy.isEmpty()) {
            busyUserIds.add(ownerIdText);
            String ownerName = StringUtils.hasText(context.ownerName()) ? context.ownerName() : "你";
            for (BusyInterval interval : organizerBusy) {
                conflicts.add(conflictVO("TIME_OVERLAP", "", interval,
                        describePersonConflict(ownerName, interval.title())));
            }
        }
        // 参会人冲突：ATTENDEE_BUSY（逐人逐区间）
        for (Participant attendee : attendeeList) {
            if (!StringUtils.hasText(attendee.userId())) {
                continue;
            }
            List<BusyInterval> intervals = mergedWindow.getOrDefault(attendee.userId(), List.of());
            if (intervals.isEmpty()) {
                continue;
            }
            busyUserIds.add(attendee.userId());
            if (attendee.userId().equals(ownerIdText)) {
                // 负责人同时列为参会人时只保留 TIME_OVERLAP，避免重复冲突项
                continue;
            }
            String attendeeName = StringUtils.hasText(attendee.name()) ? attendee.name() : attendee.userId();
            for (BusyInterval interval : intervals) {
                conflicts.add(conflictVO("ATTENDEE_BUSY", attendeeName, interval,
                        describePersonConflict(attendeeName, interval.title())));
            }
        }
        // 会议室冲突：ROOM_BUSY（明确说明是哪个会议室、被哪条日程占用）
        conflicts.addAll(detectRoomConflicts(context, startTime, endTime));
        conflicts.sort(Comparator.comparing(ScheduleConflictVO::getStartTime)
                .thenComparing(ScheduleConflictVO::getConflictType));

        List<ScheduleAlternativeVO> alternatives = new ArrayList<>();
        if (computeAlternatives && !conflicts.isEmpty()) {
            alternatives = buildAlternatives(context, startTime, endTime);
        }
        return new ConflictResult(conflicts, alternatives, busyUserIds);
    }

    /** 会议室占用区间：同租户同实体会议室在 [startTime, endTime] 内的 ACTIVE 日程；线上会议免判。 */
    private List<BusyInterval> roomBusyIntervals(ScheduleConflictContext context,
                                                 OffsetDateTime startTime, OffsetDateTime endTime) {
        if (!StringUtils.hasText(context.roomId()) || VIRTUAL_ROOM_NAME.equals(context.roomName())) {
            return List.of();
        }
        List<Schedule> overlaps = scheduleMapper.selectOverlappingForRoom(
                context.tenantId(), context.roomId(), startTime, endTime, context.excludeScheduleId());
        if (overlaps == null || overlaps.isEmpty()) {
            return List.of();
        }
        List<BusyInterval> raw = new ArrayList<>();
        for (Schedule schedule : overlaps) {
            if (schedule != null && schedule.getStartTime() != null && schedule.getEndTime() != null) {
                raw.add(new BusyInterval(schedule.getStartTime(), schedule.getEndTime(),
                        nullToEmpty(schedule.getTitle())));
            }
        }
        return mergeClamped(raw, startTime, endTime);
    }

    private List<ScheduleConflictVO> detectRoomConflicts(ScheduleConflictContext context,
                                                         OffsetDateTime startTime, OffsetDateTime endTime) {
        List<BusyInterval> busy = roomBusyIntervals(context, startTime, endTime);
        if (busy.isEmpty()) {
            return List.of();
        }
        String roomLabel = StringUtils.hasText(context.roomName()) ? context.roomName() : context.roomId();
        List<ScheduleConflictVO> conflicts = new ArrayList<>();
        for (BusyInterval interval : busy) {
            conflicts.add(conflictVO("ROOM_BUSY", roomLabel, interval,
                    "会议室「" + roomLabel + "」在该时段已被日程「"
                            + interval.titleOrDefault("其他日程") + "」占用"));
        }
        return conflicts;
    }

    private static String describePersonConflict(String name, String title) {
        String who = StringUtils.hasText(name) ? "「" + name + "」" : "该成员";
        String what = StringUtils.hasText(title) ? "「" + title + "」" : "其他日程";
        return who + "在该时段已有日程" + what;
    }

    /**
     * 候选时间：有冲突时在请求时区工作时间（09:00~18:00）内按 30 分钟步长向后搜索 7 天，
     * 仅保留组织者空闲且不早于当前时间的时段（保持原时长），按可用人数降序、开始时间升序取前 3 个。
     */
    private List<ScheduleAlternativeVO> buildAlternatives(ScheduleConflictContext context,
                                                          OffsetDateTime startTime, OffsetDateTime endTime) {
        List<ScheduleAlternativeVO> result = new ArrayList<>();
        long durationMinutes = Duration.between(startTime, endTime).toMinutes();
        if (durationMinutes <= 0 || durationMinutes > (WORKING_END_HOUR - WORKING_START_HOUR) * 60L) {
            return result;
        }
        OffsetDateTime windowStart = context.now();
        OffsetDateTime windowEnd = context.now().plusDays(ALTERNATIVE_SEARCH_DAYS);

        List<Participant> attendees = context.attendees();
        List<String> participantIds = context.participantIds();
        Map<String, List<BusyInterval>> busyMap = new HashMap<>();
        addFeishuBusy(busyMap, queryFeishuBusyQuietly(participantIds, windowStart, windowEnd));
        addInternalBusy(busyMap, context, windowStart, windowEnd);
        Map<String, List<BusyInterval>> mergedBusy = new HashMap<>();
        for (String participantId : participantIds) {
            mergedBusy.put(participantId, mergeClamped(busyMap.get(participantId), windowStart, windowEnd));
        }
        List<BusyInterval> roomBusy = roomBusyIntervals(context, windowStart, windowEnd);

        List<Candidate> candidates = new ArrayList<>();
        LocalDate firstDay = windowStart.atZoneSameInstant(context.zone()).toLocalDate();
        int totalCount = attendees.size();
        for (int dayOffset = 0; dayOffset <= ALTERNATIVE_SEARCH_DAYS; dayOffset++) {
            LocalDate day = firstDay.plusDays(dayOffset);
            LocalDateTime cursor = LocalDateTime.of(day, LocalTime.of(WORKING_START_HOUR, 0));
            LocalDateTime workEnd = LocalDateTime.of(day, LocalTime.of(WORKING_END_HOUR, 0));
            while (!cursor.plusMinutes(durationMinutes).isAfter(workEnd)) {
                OffsetDateTime slotStart = cursor.atZone(context.zone()).toOffsetDateTime()
                        .withOffsetSameInstant(ZoneOffset.UTC);
                OffsetDateTime slotEnd = slotStart.plusMinutes(durationMinutes);
                cursor = cursor.plusMinutes(ALTERNATIVE_STEP_MINUTES);
                if (slotStart.isBefore(windowStart)) {
                    continue;
                }
                if (!isFree(mergedBusy, context.ownerIdText(), slotStart, slotEnd)) {
                    continue;
                }
                if (StringUtils.hasText(context.roomId())
                        && !isFreeIntervals(roomBusy, slotStart, slotEnd)) {
                    continue;
                }
                int availableCount = 0;
                for (Participant attendee : attendees) {
                    if (!StringUtils.hasText(attendee.userId())
                            || isFree(mergedBusy, attendee.userId(), slotStart, slotEnd)) {
                        availableCount++;
                    }
                }
                candidates.add(new Candidate(slotStart, slotEnd, availableCount, totalCount));
            }
        }
        candidates.sort(Comparator.comparingInt(Candidate::availableCount).reversed()
                .thenComparing(Candidate::startTime));
        for (Candidate candidate : candidates) {
            if (result.size() >= MAX_ALTERNATIVES) {
                break;
            }
            ScheduleAlternativeVO vo = new ScheduleAlternativeVO();
            vo.setStartTime(TimeFormat.gmt(candidate.startTime()));
            vo.setEndTime(TimeFormat.gmt(candidate.endTime()));
            vo.setAvailableCount(candidate.availableCount());
            vo.setTotalCount(candidate.totalCount());
            result.add(vo);
        }
        return result;
    }

    private static boolean isFree(Map<String, List<BusyInterval>> mergedBusy, String userId,
                                  OffsetDateTime slotStart, OffsetDateTime slotEnd) {
        return isFreeIntervals(mergedBusy.get(userId), slotStart, slotEnd);
    }

    private static boolean isFreeIntervals(List<BusyInterval> intervals,
                                           OffsetDateTime slotStart, OffsetDateTime slotEnd) {
        if (intervals == null || intervals.isEmpty()) {
            return true;
        }
        for (BusyInterval interval : intervals) {
            if (slotStart.isBefore(interval.end()) && slotEnd.isAfter(interval.start())) {
                return false;
            }
        }
        return true;
    }

    private static ScheduleConflictVO conflictVO(String type, String attendeeName,
                                                 BusyInterval interval, String description) {
        ScheduleConflictVO vo = new ScheduleConflictVO();
        vo.setConflictType(type);
        vo.setAttendeeName(nullToEmpty(attendeeName));
        vo.setStartTime(TimeFormat.gmt(interval.start()));
        vo.setEndTime(TimeFormat.gmt(interval.end()));
        vo.setDescription(description);
        return vo;
    }

    /** 飞书忙闲查询（冲突检测场景）：失败静默降级为空，不阻断草稿创建/重检。 */
    private Map<String, List<FeishuCalendarPort.BusyRange>> queryFeishuBusyQuietly(List<String> userIds,
                                                                                   OffsetDateTime start,
                                                                                   OffsetDateTime end) {
        try {
            return fetchFeishuBusy(userIds, start, end);
        } catch (Exception e) {
            log.warn("feishu calendar freebusy unavailable, degrade to internal schedules: {}", e.getMessage());
            return Map.of();
        }
    }

    /** 11.8 缓存版飞书忙闲查询：同一租户/用户集合/时间范围 60 秒内复用成功结果。 */
    private Map<String, List<FeishuCalendarPort.BusyRange>> fetchFeishuBusyCached(long tenantId,
                                                                                  List<String> userIds,
                                                                                  OffsetDateTime start,
                                                                                  OffsetDateTime end) {
        String key = tenantId + "|" + String.join(",", userIds)
                + "|" + start.toInstant().toEpochMilli() + "|" + end.toInstant().toEpochMilli();
        long nowMs = currentTime().toInstant().toEpochMilli();
        CachedBusy cached = freeBusyCache.get(key);
        if (cached != null && cached.expiresAtMillis() > nowMs) {
            return cached.busy();
        }
        Map<String, List<FeishuCalendarPort.BusyRange>> busy = fetchFeishuBusy(userIds, start, end);
        if (freeBusyCache.size() >= FREE_BUSY_CACHE_MAX_ENTRIES) {
            freeBusyCache.clear();
        }
        freeBusyCache.put(key, new CachedBusy(busy, nowMs + FREE_BUSY_CACHE_TTL_MS));
        return busy;
    }

    private Map<String, List<FeishuCalendarPort.BusyRange>> fetchFeishuBusy(List<String> userIds,
                                                                            OffsetDateTime start,
                                                                            OffsetDateTime end) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        Map<String, List<FeishuCalendarPort.BusyRange>> busy =
                feishuCalendarPort.listFreeBusy(new ArrayList<>(userIds), start, end);
        return busy == null ? Map.of() : busy;
    }

    private static void addFeishuBusy(Map<String, List<BusyInterval>> busyMap,
                                      Map<String, List<FeishuCalendarPort.BusyRange>> feishuBusy) {
        if (feishuBusy == null || feishuBusy.isEmpty()) {
            return;
        }
        for (Map.Entry<String, List<FeishuCalendarPort.BusyRange>> entry : feishuBusy.entrySet()) {
            if (!StringUtils.hasText(entry.getKey()) || entry.getValue() == null) {
                continue;
            }
            for (FeishuCalendarPort.BusyRange range : entry.getValue()) {
                if (range != null && range.startTime() != null && range.endTime() != null
                        && range.endTime().isAfter(range.startTime())) {
                    busyMap.computeIfAbsent(entry.getKey().trim(), k -> new ArrayList<>())
                            .add(new BusyInterval(range.startTime(), range.endTime()));
                }
            }
        }
    }

    /** 平台内部 schedule 占用：仅按数字 userId 查询（Mapper 以 BIGINT 比较 organizer_id）。 */
    private void addInternalBusy(Map<String, List<BusyInterval>> busyMap, ScheduleConflictContext context,
                                 OffsetDateTime startTime, OffsetDateTime endTime) {
        List<String> numericIds = context.numericParticipantIds();
        if (numericIds.isEmpty()) {
            return;
        }
        List<Schedule> overlaps = scheduleMapper.selectOverlappingForUsers(new ScheduleOverlapQuery(
                context.tenantId(), numericIds, context.excludeScheduleId(), startTime, endTime));
        if (overlaps == null) {
            return;
        }
        List<String> participantIds = context.participantIds();
        for (Schedule schedule : overlaps) {
            if (schedule == null || schedule.getStartTime() == null || schedule.getEndTime() == null) {
                continue;
            }
            Set<String> involved = new HashSet<>();
            for (ScheduleAttendeeVO attendee : parseScheduleAttendees(schedule.getAttendees())) {
                if (StringUtils.hasText(attendee.getUserId())) {
                    involved.add(attendee.getUserId().trim());
                }
            }
            // 占用仅按实际参会人判定：SQL 按「组织者或参会人」粗筛，此处精筛——
            // 有参会人时只认参会人（创建者代他人建日程不占用创建者时段），无参会人才回落创建者
            if (involved.isEmpty() && schedule.getOrganizerId() != null) {
                involved.add(String.valueOf(schedule.getOrganizerId()));
            }
            for (String participantId : participantIds) {
                if (numericIds.contains(participantId) && involved.contains(participantId)) {
                    busyMap.computeIfAbsent(participantId, k -> new ArrayList<>())
                            .add(new BusyInterval(schedule.getStartTime(), schedule.getEndTime(),
                                    nullToEmpty(schedule.getTitle())));
                }
            }
        }
    }

    /** 将原始忙闲区间截断到 [windowStart, windowEnd] 并合并重叠/相接区间，按开始时间升序。 */
    private static List<BusyInterval> mergeClamped(List<BusyInterval> raw,
                                                   OffsetDateTime windowStart, OffsetDateTime windowEnd) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<BusyInterval> clamped = new ArrayList<>();
        for (BusyInterval interval : raw) {
            if (interval == null || interval.start() == null || interval.end() == null) {
                continue;
            }
            if (!interval.start().isBefore(windowEnd) || !interval.end().isAfter(windowStart)) {
                continue;
            }
            OffsetDateTime s = interval.start().isBefore(windowStart) ? windowStart : interval.start();
            OffsetDateTime e = interval.end().isAfter(windowEnd) ? windowEnd : interval.end();
            if (e.isAfter(s)) {
                clamped.add(new BusyInterval(s, e, interval.title()));
            }
        }
        clamped.sort(Comparator.comparing(BusyInterval::start).thenComparing(BusyInterval::end));
        List<BusyInterval> merged = new ArrayList<>();
        for (BusyInterval interval : clamped) {
            if (merged.isEmpty()) {
                merged.add(interval);
                continue;
            }
            BusyInterval last = merged.get(merged.size() - 1);
            if (!interval.start().isAfter(last.end())) {
                OffsetDateTime newEnd = interval.end().isAfter(last.end()) ? interval.end() : last.end();
                merged.set(merged.size() - 1, new BusyInterval(last.start(), newEnd,
                        joinBusyTitles(last.title(), interval.title())));
            } else {
                merged.add(interval);
            }
        }
        return merged;
    }

    private static String joinBusyTitles(String first, String second) {
        LinkedHashSet<String> titles = new LinkedHashSet<>();
        if (StringUtils.hasText(first)) {
            titles.add(first.trim());
        }
        if (StringUtils.hasText(second)) {
            titles.add(second.trim());
        }
        String joined = String.join("、", titles);
        return joined.length() > 80 ? joined.substring(0, 80) : joined;
    }

    // =====================================================================
    // 草稿与日程的读取、访问控制
    // =====================================================================

    private Schedule requireSchedule(long tenantId, String scheduleIdRaw) {
        long id = parseId(scheduleIdRaw, "scheduleId");
        Schedule schedule = scheduleMapper.selectByIdAndTenant(id, tenantId);
        if (schedule == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "schedule not found: " + scheduleIdRaw);
        }
        return schedule;
    }

    /** 可见性：本人组织或本人参会（attendees JSONB userId 匹配），或数据范围为全租户（ALL） */
    private boolean canView(Schedule schedule, long userId, boolean allScope) {
        if (allScope) {
            return true;
        }
        if (schedule.getOrganizerId() != null && schedule.getOrganizerId() == userId) {
            return true;
        }
        String userIdText = String.valueOf(userId);
        for (ScheduleAttendeeVO attendee : parseScheduleAttendees(schedule.getAttendees())) {
            if (userIdText.equals(attendee.getUserId())) {
                return true;
            }
        }
        return false;
    }

    /** 修改/取消权限：组织者本人，或数据范围为全租户（ALL）的管理者/平台管理员 */
    private boolean canManage(Schedule schedule, long userId, UserPrincipal principal) {
        if (dataScopeService.isAllScope(principal)) {
            return true;
        }
        return schedule.getOrganizerId() != null && schedule.getOrganizerId() == userId;
    }

    private List<ScheduleDraftAttendeeVO> buildDraftAttendees(String tenantIdText, List<String> attendeeIds) {
        List<ScheduleDraftAttendeeVO> result = new ArrayList<>();
        if (attendeeIds == null || attendeeIds.isEmpty()) {
            return result;
        }
        Map<String, UserDirectoryPort.UserInfo> userMap = new HashMap<>();
        List<UserDirectoryPort.UserInfo> users = userDirectoryPort.findByIds(tenantIdText, attendeeIds);
        if (users != null) {
            for (UserDirectoryPort.UserInfo user : users) {
                if (user != null && StringUtils.hasText(user.userId())) {
                    userMap.put(user.userId(), user);
                }
            }
        }
        for (String attendeeId : attendeeIds) {
            ScheduleDraftAttendeeVO vo = new ScheduleDraftAttendeeVO();
            vo.setUserId(attendeeId);
            UserDirectoryPort.UserInfo user = userMap.get(attendeeId);
            if (user == null) {
                vo.setName("");
                vo.setEmail("");
                vo.setMatchedFlag(false);
            } else {
                vo.setName(nullToEmpty(user.name()));
                vo.setEmail(nullToEmpty(user.email()));
                vo.setMatchedFlag(true);
            }
            vo.setBusyFlag(false);
            result.add(vo);
        }
        return result;
    }

    /**
     * 11.1 自然语言参与人：把解析出的 token（姓名/邮箱/userId）经目录解析后追加到草稿参会人列表。
     *
     * <p>MATCHED → userId/name/email + matchedFlag=true；AMBIGUOUS → userId=""、name=原文、matchedFlag=false、
     * ambiguous=true（不自动选人）；NOT_FOUND → userId=""、name=原文、matchedFlag=false。与结构化入参及已追加项
     * 按 userId / 文本去重，总数不超过 {@link #MAX_DRAFT_ATTENDEES}。未匹配/歧义不阻断草稿创建，
     * 也不参与冲突检测（toParticipants 跳过空 userId）。</p>
     */
    private void appendResolvedAttendees(List<ScheduleDraftAttendeeVO> attendees, String tenantIdText,
                                         List<String> tokens) {
        if (attendees == null || tokens == null || tokens.isEmpty()) {
            return;
        }
        List<UserDirectoryPort.UserMatch> matches = userDirectoryPort.resolveByTokens(tenantIdText, tokens);
        if (matches == null || matches.isEmpty()) {
            return;
        }
        Set<String> existingUserIds = new HashSet<>();
        Set<String> existingNames = new HashSet<>();
        for (ScheduleDraftAttendeeVO attendee : attendees) {
            if (attendee == null) {
                continue;
            }
            if (StringUtils.hasText(attendee.getUserId())) {
                existingUserIds.add(attendee.getUserId().trim());
            }
            if (StringUtils.hasText(attendee.getName())) {
                existingNames.add(attendee.getName().trim().toLowerCase());
            }
        }
        for (UserDirectoryPort.UserMatch match : matches) {
            if (match == null || !StringUtils.hasText(match.token())) {
                continue;
            }
            if (attendees.size() >= MAX_DRAFT_ATTENDEES) {
                break;
            }
            String token = match.token().trim();
            if (match.status() == UserDirectoryPort.MatchStatus.MATCHED
                    && match.user() != null && StringUtils.hasText(match.user().userId())) {
                String matchedId = match.user().userId().trim();
                if (!existingUserIds.add(matchedId)) {
                    continue;
                }
                ScheduleDraftAttendeeVO vo = new ScheduleDraftAttendeeVO();
                vo.setUserId(matchedId);
                vo.setName(nullToEmpty(match.user().name()));
                vo.setEmail(nullToEmpty(match.user().email()));
                vo.setMatchedFlag(true);
                vo.setAmbiguous(false);
                vo.setBusyFlag(false);
                attendees.add(vo);
                if (StringUtils.hasText(vo.getName())) {
                    existingNames.add(vo.getName().trim().toLowerCase());
                }
                continue;
            }
            boolean ambiguous = match.status() == UserDirectoryPort.MatchStatus.AMBIGUOUS;
            // 结构化入参已给出同一标识（如未命中的数字 userId）或同名项时不重复追加
            if (existingUserIds.contains(token) || !existingNames.add(token.toLowerCase())) {
                continue;
            }
            ScheduleDraftAttendeeVO vo = new ScheduleDraftAttendeeVO();
            vo.setUserId("");
            vo.setName(token);
            vo.setEmail("");
            vo.setMatchedFlag(false);
            vo.setAmbiguous(ambiguous);
            vo.setBusyFlag(false);
            attendees.add(vo);
        }
    }

    /** 审计统计：参与人匹配数/总数、未匹配（非歧义）数、歧义数；只记数字，不打印姓名原文。 */
    private static String attendeeStats(List<ScheduleDraftAttendeeVO> attendees) {
        int total = 0;
        int matched = 0;
        int ambiguous = 0;
        if (attendees != null) {
            for (ScheduleDraftAttendeeVO attendee : attendees) {
                if (attendee == null) {
                    continue;
                }
                total++;
                if (Boolean.TRUE.equals(attendee.getMatchedFlag())) {
                    matched++;
                } else if (Boolean.TRUE.equals(attendee.getAmbiguous())) {
                    ambiguous++;
                }
            }
        }
        return "attendees=" + matched + "/" + total
                + ",unmatched=" + (total - matched - ambiguous) + ",ambiguous=" + ambiguous;
    }

    /** 11.6 参会人变更：保留既有参会人的姓名/状态，新参会人经目录解析姓名并置 INVITED。 */
    private List<ScheduleAttendeeVO> rebuildScheduleAttendees(String tenantIdText, List<String> attendeeIds,
                                                             List<ScheduleAttendeeVO> existing) {
        Map<String, ScheduleAttendeeVO> existingMap = new LinkedHashMap<>();
        if (existing != null) {
            for (ScheduleAttendeeVO attendee : existing) {
                if (attendee != null && StringUtils.hasText(attendee.getUserId())) {
                    existingMap.put(attendee.getUserId(), attendee);
                }
            }
        }
        Map<String, UserDirectoryPort.UserInfo> userMap = new HashMap<>();
        if (!attendeeIds.isEmpty()) {
            List<UserDirectoryPort.UserInfo> users = userDirectoryPort.findByIds(tenantIdText, attendeeIds);
            if (users != null) {
                for (UserDirectoryPort.UserInfo user : users) {
                    if (user != null && StringUtils.hasText(user.userId())) {
                        userMap.put(user.userId(), user);
                    }
                }
            }
        }
        List<ScheduleAttendeeVO> result = new ArrayList<>();
        for (String attendeeId : attendeeIds) {
            ScheduleAttendeeVO previous = existingMap.get(attendeeId);
            if (previous != null) {
                ScheduleAttendeeVO copy = new ScheduleAttendeeVO();
                copy.setUserId(attendeeId);
                copy.setName(nullToEmpty(previous.getName()));
                copy.setStatus(StringUtils.hasText(previous.getStatus()) ? previous.getStatus() : "INVITED");
                result.add(copy);
                continue;
            }
            ScheduleAttendeeVO vo = new ScheduleAttendeeVO();
            vo.setUserId(attendeeId);
            UserDirectoryPort.UserInfo user = userMap.get(attendeeId);
            vo.setName(user == null ? "" : nullToEmpty(user.name()));
            vo.setStatus("INVITED");
            result.add(vo);
        }
        return result;
    }

    private static List<String> extractAttendeeIds(List<ScheduleAttendeeVO> attendees) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        if (attendees != null) {
            for (ScheduleAttendeeVO attendee : attendees) {
                if (attendee != null && StringUtils.hasText(attendee.getUserId())) {
                    ids.add(attendee.getUserId().trim());
                }
            }
        }
        return new ArrayList<>(ids);
    }

    private static List<Participant> toParticipants(List<ScheduleDraftAttendeeVO> attendees) {
        List<Participant> result = new ArrayList<>();
        if (attendees != null) {
            for (ScheduleDraftAttendeeVO attendee : attendees) {
                if (attendee != null && StringUtils.hasText(attendee.getUserId())) {
                    result.add(new Participant(attendee.getUserId().trim(), nullToEmpty(attendee.getName())));
                }
            }
        }
        return result;
    }

    private static List<Participant> toParticipantsFromSchedule(List<ScheduleAttendeeVO> attendees) {
        List<Participant> result = new ArrayList<>();
        if (attendees != null) {
            for (ScheduleAttendeeVO attendee : attendees) {
                if (attendee != null && StringUtils.hasText(attendee.getUserId())) {
                    result.add(new Participant(attendee.getUserId().trim(), nullToEmpty(attendee.getName())));
                }
            }
        }
        return result;
    }

    private static void applyAttendeeBusyFlags(List<ScheduleDraftAttendeeVO> attendees, Set<String> busyUserIds) {
        if (attendees == null || busyUserIds == null || busyUserIds.isEmpty()) {
            return;
        }
        for (ScheduleDraftAttendeeVO attendee : attendees) {
            if (attendee != null && StringUtils.hasText(attendee.getUserId())) {
                attendee.setBusyFlag(busyUserIds.contains(attendee.getUserId().trim()));
            }
        }
    }

    // =====================================================================
    // 状态机与草稿校验
    // =====================================================================

    private static boolean hasAnyStructuredField(CreateScheduleDraftRequest request) {
        return request.getTitle() != null
                || request.getPriority() != null
                || request.getDescription() != null
                || request.getStartTime() != null
                || request.getEndTime() != null
                || request.getAttendeeUserIds() != null
                || request.getLocation() != null
                || request.getRoomId() != null
                || request.getReminderMinutes() != null;
    }

    private static List<String> computeMissingFields(String title, OffsetDateTime startTime, OffsetDateTime endTime) {
        List<String> missing = new ArrayList<>();
        if (!StringUtils.hasText(title)) {
            missing.add("title");
        }
        if (startTime == null) {
            missing.add("startTime");
        }
        if (endTime == null) {
            missing.add("endTime");
        }
        return missing;
    }

    private static String resolveDraftStatus(List<String> missingFields, List<ScheduleConflictVO> conflicts) {
        if (missingFields != null && !missingFields.isEmpty()) {
            return "DRAFT";
        }
        if (conflicts != null && !conflicts.isEmpty()) {
            return "CONFLICT";
        }
        return "READY";
    }

    private static boolean isDraftExpired(ScheduleDraft draft, OffsetDateTime now) {
        if (draft.getCreatedAt() == null) {
            return false;
        }
        return draft.getCreatedAt().plusDays(DRAFT_TTL_DAYS).isBefore(now);
    }

    // =====================================================================
    // VO 转换
    // =====================================================================

    private ScheduleDraftVO toDraftVO(ScheduleDraft draft) {
        ScheduleDraftVO vo = new ScheduleDraftVO();
        vo.setDraftId(String.valueOf(draft.getId()));
        vo.setSource(nullToEmpty(draft.getSource()));
        vo.setRawText(nullToEmpty(draft.getRawText()));
        vo.setTimeZone(StringUtils.hasText(draft.getTimeZone()) ? draft.getTimeZone() : DEFAULT_TIME_ZONE);
        vo.setTitle(nullToEmpty(draft.getTitle()));
        vo.setPriority(normalizePriority(draft.getPriority()));
        vo.setDescription(nullToEmpty(draft.getDescription()));
        vo.setStartTime(TimeFormat.gmt(draft.getStartTime()));
        vo.setEndTime(TimeFormat.gmt(draft.getEndTime()));
        vo.setLocation(nullToEmpty(draft.getLocation()));
        vo.setAttendees(parseDraftAttendees(draft.getAttendees()));
        vo.setRoomId(nullToEmpty(draft.getRoomId()));
        vo.setRoomName(nullToEmpty(draft.getRoomName()));
        vo.setReminderMinutes(parseIntList(draft.getReminderMinutes()));
        vo.setConflicts(parseObjectList(draft.getConflicts(), new TypeReference<List<ScheduleConflictVO>>() {
        }));
        vo.setAlternatives(parseObjectList(draft.getAlternatives(), new TypeReference<List<ScheduleAlternativeVO>>() {
        }));
        vo.setMissingFields(parseStringList(draft.getMissingFields()));
        vo.setStatus(nullToEmpty(draft.getStatus()));
        vo.setVersion(draft.getVersion() == null ? 0 : draft.getVersion());
        vo.setCreatedAt(TimeFormat.gmt(draft.getCreatedAt()));
        vo.setUpdatedAt(TimeFormat.gmt(draft.getUpdatedAt()));
        return vo;
    }

    private ScheduleVO toScheduleVO(Schedule schedule) {
        ScheduleVO vo = new ScheduleVO();
        vo.setScheduleId(String.valueOf(schedule.getId()));
        vo.setTitle(nullToEmpty(schedule.getTitle()));
        vo.setPriority(normalizePriority(schedule.getPriority()));
        vo.setDescription(nullToEmpty(schedule.getDescription()));
        vo.setStartTime(TimeFormat.gmt(schedule.getStartTime()));
        vo.setEndTime(TimeFormat.gmt(schedule.getEndTime()));
        vo.setLocation(nullToEmpty(schedule.getLocation()));
        vo.setOrganizerId(schedule.getOrganizerId() == null ? "" : String.valueOf(schedule.getOrganizerId()));
        vo.setOrganizerName(nullToEmpty(schedule.getOrganizerName()));
        vo.setAttendees(parseScheduleAttendees(schedule.getAttendees()));
        vo.setRoomId(nullToEmpty(schedule.getRoomId()));
        vo.setRoomName(nullToEmpty(schedule.getRoomName()));
        vo.setSource(StringUtils.hasText(schedule.getSource()) ? schedule.getSource() : "PLATFORM");
        vo.setExternalEventId(nullToEmpty(schedule.getExternalEventId()));
        vo.setSyncStatus(StringUtils.hasText(schedule.getSyncStatus()) ? schedule.getSyncStatus() : "PENDING_CONFIRM");
        vo.setStatus(StringUtils.hasText(schedule.getStatus()) ? schedule.getStatus() : "ACTIVE");
        vo.setReminderMinutes(parseIntList(schedule.getReminderMinutes()));
        vo.setVersion(schedule.getVersion() == null ? 0 : schedule.getVersion());
        vo.setCreatedAt(TimeFormat.gmt(schedule.getCreatedAt()));
        vo.setUpdatedAt(TimeFormat.gmt(schedule.getUpdatedAt()));
        return vo;
    }

    private ConfirmationRefVO toConfirmationRef(ConfirmationPort.CreatedConfirmation created,
                                                 OffsetDateTime fallbackExpiresAt) {
        ConfirmationRefVO vo = new ConfirmationRefVO();
        vo.setConfirmationId(created.confirmationId());
        vo.setStatus(StringUtils.hasText(created.status()) ? created.status() : "PENDING");
        vo.setExpiresAt(TimeFormat.gmt(created.expiresAt() != null ? created.expiresAt() : fallbackExpiresAt));
        return vo;
    }

    // =====================================================================
    // JSON 解析与校验
    // =====================================================================

    private List<ScheduleDraftAttendeeVO> parseDraftAttendees(String json) {
        return parseObjectList(json, new TypeReference<List<ScheduleDraftAttendeeVO>>() {
        });
    }

    private List<ScheduleAttendeeVO> parseScheduleAttendees(String json) {
        return parseObjectList(json, new TypeReference<List<ScheduleAttendeeVO>>() {
        });
    }

    private <T> List<T> parseObjectList(String json, TypeReference<List<T>> type) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            List<T> stored = objectMapper.readValue(json, type);
            List<T> result = new ArrayList<>();
            if (stored != null) {
                for (T item : stored) {
                    if (item != null) {
                        result.add(item);
                    }
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("failed to parse schedule json: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<Integer> parseIntList(String json) {
        List<Integer> parsed = parseObjectList(json, new TypeReference<List<Integer>>() {
        });
        List<Integer> result = new ArrayList<>();
        for (Integer value : parsed) {
            if (value != null) {
                result.add(value);
            }
        }
        return result;
    }

    private List<String> parseStringList(String json) {
        return parseObjectList(json, new TypeReference<List<String>>() {
        });
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? List.of() : value);
        } catch (Exception e) {
            throw BizException.internal("failed to serialize schedule json: " + e.getMessage());
        }
    }

    private static ZoneId parseZone(String raw) {
        try {
            return ZoneId.of(raw);
        } catch (DateTimeException | NullPointerException e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "invalid timeZone: " + raw);
        }
    }

    /** 请求优先级校验：缺省/空按 MEDIUM，非法枚举 A0402。 */
    private static String normalizeRequestPriority(String raw) {
        if (!StringUtils.hasText(raw)) {
            return DEFAULT_PRIORITY;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (!PRIORITIES.contains(value)) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "priority must be LOW, MEDIUM, HIGH or URGENT: " + raw);
        }
        return value;
    }

    /** 存量/确认单 payload 优先级归一：缺省、空或非法值回落 MEDIUM。 */
    private static String normalizePriority(String raw) {
        if (!StringUtils.hasText(raw)) {
            return DEFAULT_PRIORITY;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        return PRIORITIES.contains(value) ? value : DEFAULT_PRIORITY;
    }

    private static List<Integer> validateReminderMinutes(List<Integer> values) {
        List<Integer> result = new ArrayList<>();
        if (values == null) {
            return result;
        }
        Set<Integer> seen = new LinkedHashSet<>();
        for (Integer value : values) {
            if (value == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "reminderMinutes must not contain null items");
            }
            if (value < 0 || value > MAX_REMINDER_MINUTES) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                        "reminderMinutes must be between 0 and " + MAX_REMINDER_MINUTES + ", got " + value);
            }
            if (seen.add(value)) {
                result.add(value);
            }
        }
        return result;
    }

    private static List<String> normalizeAttendeeIds(List<String> values) {
        if (values == null) {
            return new ArrayList<>();
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String raw : values) {
            if (!StringUtils.hasText(raw)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "attendeeUserIds must not contain blank items");
            }
            result.add(raw.trim());
            if (result.size() > MAX_DRAFT_ATTENDEES) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                        "attendeeUserIds must contain at most " + MAX_DRAFT_ATTENDEES + " users");
            }
        }
        return new ArrayList<>(result);
    }

    private static List<String> normalizeUserIds(List<String> values, String field, int max) {
        if (values == null || values.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_MISSING, field + " is required");
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String raw : values) {
            if (!StringUtils.hasText(raw)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, field + " must not contain blank items");
            }
            result.add(raw.trim());
        }
        if (result.size() > max) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    field + " must contain at most " + max + " users, got " + result.size());
        }
        return new ArrayList<>(result);
    }

    // =====================================================================
    // 通用工具
    // =====================================================================

    /** 当前时刻（UTC）；独立方法便于测试替换时间源。 */
    protected OffsetDateTime currentTime() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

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
        Long id = parseLongOrNull(raw);
        if (id == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, field + " must be a numeric id: " + raw);
        }
        return id;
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

    private static OffsetDateTime toUtc(LocalDateTime value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    private void audit(UserPrincipal principal, String action, String resourceId, AuditOutcome outcome) {
        try {
            auditPort.record(new AuditPort.AuditEvent(principal.tenantId(), principal.userId(),
                    action, "SCHEDULE", resourceId, outcome.result(), outcome.detail()));
        } catch (Exception e) {
            log.warn("failed to write audit log: action={}, resourceId={}, error={}", action, resourceId, e.getMessage());
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    // =====================================================================
    // 内部数据结构
    // =====================================================================

    /** 冲突检测上下文：创建者、参会人、会议室、排除日程、时区与当前时间。 */
    private record ScheduleConflictContext(long tenantId, long creatorId, String creatorName,
                                           List<Participant> attendees, String roomId, String roomName,
                                           Long excludeScheduleId, ZoneId zone, OffsetDateTime now) {

        ScheduleConflictContext {
            attendees = attendees == null ? List.of() : attendees;
            creatorName = creatorName == null ? "" : creatorName;
            roomId = roomId == null ? "" : roomId;
            roomName = roomName == null ? "" : roomName;
        }

        /** 实际负责人：参会人中的第一位（无参会人时回落创建者）。创建者不自动算占用。 */
        String ownerIdText() {
            for (Participant attendee : attendees) {
                if (StringUtils.hasText(attendee.userId())) {
                    return attendee.userId();
                }
            }
            return String.valueOf(creatorId);
        }

        /** 实际负责人姓名：无参会人时取创建者姓名，避免冲突提示显示数字账号。 */
        String ownerName() {
            String ownerId = ownerIdText();
            for (Participant attendee : attendees) {
                if (ownerId.equals(attendee.userId())) {
                    return StringUtils.hasText(attendee.name()) ? attendee.name() : "";
                }
            }
            return creatorName;
        }

        /** 真正占用时间的参与者：仅参会人；无参会人时回落创建者。 */
        List<String> participantIds() {
            LinkedHashSet<String> ids = new LinkedHashSet<>();
            for (Participant attendee : attendees) {
                if (StringUtils.hasText(attendee.userId())) {
                    ids.add(attendee.userId());
                }
            }
            if (ids.isEmpty()) {
                ids.add(String.valueOf(creatorId));
            }
            return new ArrayList<>(ids);
        }

        /** 仅数字 userId 字符串（Mapper 以 BIGINT 比较 organizer_id）。 */
        List<String> numericParticipantIds() {
            List<String> numericIds = new ArrayList<>();
            for (String participantId : participantIds()) {
                if (parseLongOrNull(participantId) != null) {
                    numericIds.add(participantId);
                }
            }
            return numericIds;
        }
    }

    private record Participant(String userId, String name) {
    }

    private record BusyInterval(OffsetDateTime start, OffsetDateTime end, String title) {
        BusyInterval(OffsetDateTime start, OffsetDateTime end) {
            this(start, end, "");
        }

        String titleOrDefault(String fallback) {
            return StringUtils.hasText(title) ? title : fallback;
        }
    }

    private record Candidate(OffsetDateTime startTime, OffsetDateTime endTime,
                             int availableCount, int totalCount) {
    }

    private record CachedBusy(Map<String, List<FeishuCalendarPort.BusyRange>> busy, long expiresAtMillis) {
    }

    private record ConflictResult(List<ScheduleConflictVO> conflicts,
                                  List<ScheduleAlternativeVO> alternatives,
                                  Set<String> busyUserIds) {
    }
}
