package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 6.1 真实飞书日历端口：对应 16.2 的 {@code feishu_calendar_list_freebusy} /
 * {@code feishu_calendar_create_event} / {@code feishu_calendar_update_event} /
 * {@code feishu_calendar_delete_event}。
 *
 * <p>接口映射（飞书开放平台 calendar v4，均使用 tenant_access_token）：</p>
 * <ul>
 *   <li>忙闲：{@code POST /open-apis/calendar/v4/freebusy/list?user_id_type=open_id}
 *       body {@code {time_min, time_max, user_id}}（单用户，按入参用户逐个调用）→ {@code data.freebusy_list[]}；</li>
 *   <li>创建：{@code POST /open-apis/calendar/v4/calendars/{calendarId}/events?user_id_type=open_id}，
 *       {@code start_time/end_time} 用 {@code {timestamp: 秒, timezone: Asia/Shanghai}}，
 *       {@code attendees[]} 为 {@code {type: user, user_id}}，返回 {@code data.event_id} 与
 *       {@code data.vchat.meeting_url}；</li>
 *   <li>更新：{@code PATCH .../calendars/{calendarId}/events/{eventId}}（仅传非空字段）；</li>
 *   <li>取消：{@code DELETE .../calendars/{calendarId}/events/{eventId}}，对已取消/不存在的事件按幂等成功处理。</li>
 * </ul>
 *
 * <p>日历 ID 来自 {@code yushou.feishu.calendar-id}（应用须为日历协作者）；未配置时写操作快速失败 C0201。
 * 飞书创建事件无 {@code client_token} 字段，{@code idempotencyKey} 由进程内有界缓存做同键去重（返回首次 eventId）；
 * 更新/取消天然幂等。</p>
 */
public class RealFeishuCalendarPort implements FeishuCalendarPort {

    private static final String TIMEZONE = "Asia/Shanghai";
    private static final DateTimeFormatter RFC3339 = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final int MAX_FREEBUSY_USERS = 20;
    private static final int IDEMPOTENCY_CACHE_SIZE = 512;

    private final FeishuOpenApiClient client;
    private final String calendarId;
    private final Map<String, CreatedEvent> createdEventCache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CreatedEvent> eldest) {
            return size() > IDEMPOTENCY_CACHE_SIZE;
        }
    };

    public RealFeishuCalendarPort(FeishuOpenApiClient client, String calendarId) {
        this.client = client;
        this.calendarId = calendarId == null ? "" : calendarId.trim();
    }

    @Override
    public Map<String, List<BusyRange>> listFreeBusy(List<String> userIds, OffsetDateTime startTime,
                                                     OffsetDateTime endTime) {
        if (userIds == null || userIds.isEmpty()) {
            throw BizException.paramMissing("userIds is required");
        }
        if (userIds.size() > MAX_FREEBUSY_USERS) {
            throw BizException.paramInvalid("userIds size must be <= " + MAX_FREEBUSY_USERS);
        }
        if (startTime == null || endTime == null || !startTime.isBefore(endTime)) {
            throw BizException.paramInvalid("startTime must be before endTime");
        }
        Map<String, List<BusyRange>> result = new LinkedHashMap<>();
        Map<String, String> query = new LinkedHashMap<>();
        query.put("user_id_type", "open_id");
        for (String userId : userIds) {
            if (!StringUtils.hasText(userId)) {
                continue;
            }
            // 飞书 freebusy/list 单次只接收一个 user_id（user_ids 数组仅适用于 freebusy/batch）
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("time_min", startTime.format(RFC3339));
            body.put("time_max", endTime.format(RFC3339));
            body.put("user_id", userId);
            JsonNode data = client.post("/open-apis/calendar/v4/freebusy/list", query, body).path("data");
            List<BusyRange> ranges = new ArrayList<>();
            JsonNode list = data.path("freebusy_list");
            if (list.isArray()) {
                for (JsonNode item : list) {
                    addRange(ranges, item.path("start_time"), item.path("end_time"));
                }
            }
            result.put(userId, ranges);
        }
        return result;
    }

    @Override
    public CreatedEvent createEvent(CreateEventCommand command) {
        if (command == null) {
            throw BizException.paramMissing("command is required");
        }
        if (!StringUtils.hasText(command.summary())) {
            throw BizException.paramMissing("summary is required");
        }
        if (command.startTime() == null || command.endTime() == null
                || !command.startTime().isBefore(command.endTime())) {
            throw BizException.paramInvalid("startTime must be before endTime");
        }
        String key = command.idempotencyKey();
        if (StringUtils.hasText(key)) {
            synchronized (createdEventCache) {
                CreatedEvent cached = createdEventCache.get(key);
                if (cached != null) {
                    return cached;
                }
            }
        }
        requireCalendarId();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("summary", command.summary());
        body.put("need_notification", true);
        body.put("start_time", feishuTime(command.startTime()));
        body.put("end_time", feishuTime(command.endTime()));
        if (command.attendeeUserIds() != null && !command.attendeeUserIds().isEmpty()) {
            List<Map<String, Object>> attendees = new ArrayList<>();
            for (String userId : command.attendeeUserIds()) {
                if (!StringUtils.hasText(userId)) {
                    continue;
                }
                Map<String, Object> attendee = new LinkedHashMap<>();
                attendee.put("type", "user");
                attendee.put("user_id", userId);
                attendees.add(attendee);
            }
            if (!attendees.isEmpty()) {
                body.put("attendees", attendees);
                body.put("attendee_ability", "can_modify_event");
            }
        }
        String locationName = StringUtils.hasText(command.location()) ? command.location() : command.roomId();
        if (StringUtils.hasText(locationName)) {
            Map<String, Object> location = new LinkedHashMap<>();
            location.put("name", locationName);
            body.put("location", location);
        }
        if (command.reminderMinutes() != null && !command.reminderMinutes().isEmpty()) {
            List<Map<String, Object>> reminders = new ArrayList<>();
            for (Integer minutes : command.reminderMinutes()) {
                if (minutes == null || minutes < 0) {
                    continue;
                }
                Map<String, Object> reminder = new LinkedHashMap<>();
                reminder.put("minutes", minutes);
                reminders.add(reminder);
            }
            if (!reminders.isEmpty()) {
                body.put("reminders", reminders);
            }
        }
        JsonNode data = client.post("/open-apis/calendar/v4/calendars/" + encode(calendarId) + "/events",
                Map.of("user_id_type", "open_id"), body).path("data");
        // 飞书创建日程响应为 {"event": {"event_id": ..., "vchat": {...}}}；兼容扁平结构
        JsonNode event = data.path("event").isObject() ? data.path("event") : data;
        String eventId = event.path("event_id").asText("");
        if (!StringUtils.hasText(eventId)) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu calendar response missing event_id");
        }
        String meetingUrl = event.path("vchat").path("meeting_url").asText("");
        if (!StringUtils.hasText(meetingUrl)) {
            meetingUrl = event.path("meeting_url").asText("");
        }
        CreatedEvent created = new CreatedEvent(eventId, meetingUrl);
        if (StringUtils.hasText(key)) {
            synchronized (createdEventCache) {
                createdEventCache.put(key, created);
            }
        }
        return created;
    }

    @Override
    public UpdatedEvent updateEvent(UpdateEventCommand command) {
        if (command == null || !StringUtils.hasText(command.eventId())) {
            throw BizException.paramMissing("eventId is required");
        }
        requireCalendarId();
        Map<String, Object> body = new LinkedHashMap<>();
        if (StringUtils.hasText(command.summary())) {
            body.put("summary", command.summary());
        }
        if (command.startTime() != null) {
            body.put("start_time", feishuTime(command.startTime()));
        }
        if (command.endTime() != null) {
            body.put("end_time", feishuTime(command.endTime()));
        }
        if (StringUtils.hasText(command.location())) {
            Map<String, Object> location = new LinkedHashMap<>();
            location.put("name", command.location());
            body.put("location", location);
        }
        if (command.attendeeUserIds() != null && !command.attendeeUserIds().isEmpty()) {
            List<Map<String, Object>> attendees = new ArrayList<>();
            for (String userId : command.attendeeUserIds()) {
                if (!StringUtils.hasText(userId)) {
                    continue;
                }
                Map<String, Object> attendee = new LinkedHashMap<>();
                attendee.put("type", "user");
                attendee.put("user_id", userId);
                attendees.add(attendee);
            }
            if (!attendees.isEmpty()) {
                body.put("attendees", attendees);
            }
        }
        if (command.reminderMinutes() != null && !command.reminderMinutes().isEmpty()) {
            List<Map<String, Object>> reminders = new ArrayList<>();
            for (Integer minutes : command.reminderMinutes()) {
                if (minutes == null || minutes < 0) {
                    continue;
                }
                Map<String, Object> reminder = new LinkedHashMap<>();
                reminder.put("minutes", minutes);
                reminders.add(reminder);
            }
            if (!reminders.isEmpty()) {
                body.put("reminders", reminders);
            }
        }
        if (body.isEmpty()) {
            return new UpdatedEvent(command.eventId(), false);
        }
        JsonNode data = client.patch("/open-apis/calendar/v4/calendars/" + encode(calendarId)
                + "/events/" + encode(command.eventId()), Map.of("user_id_type", "open_id"), body).path("data");
        JsonNode event = data.path("event").isObject() ? data.path("event") : data;
        String eventId = event.path("event_id").asText("");
        return new UpdatedEvent(StringUtils.hasText(eventId) ? eventId : command.eventId(), true);
    }

    @Override
    public DeletedEvent deleteEvent(String eventId, String idempotencyKey) {
        if (!StringUtils.hasText(eventId)) {
            throw BizException.paramMissing("eventId is required");
        }
        requireCalendarId();
        try {
            client.delete("/open-apis/calendar/v4/calendars/" + encode(calendarId)
                    + "/events/" + encode(eventId), Map.of("user_id_type", "open_id"), null);
            return new DeletedEvent(eventId, true);
        } catch (BizException e) {
            // 飞书对已取消/不存在的事件返回业务错误：按幂等语义视为取消成功
            String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
            if (ErrorCode.FEISHU_API_ERROR.getCode().equals(e.getErrorCode())
                    && (msg.contains("not found") || msg.contains("not exist") || msg.contains("deleted")
                    || msg.contains("canceled") || msg.contains("cancelled") || msg.contains("193001"))) {
                return new DeletedEvent(eventId, true);
            }
            throw e;
        }
    }

    private void requireCalendarId() {
        if (!StringUtils.hasText(calendarId)) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR,
                    "feishu calendar-id is not configured for real calendar adapter");
        }
    }

    private Map<String, Object> feishuTime(OffsetDateTime time) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("timestamp", String.valueOf(time.toEpochSecond()));
        value.put("timezone", TIMEZONE);
        return value;
    }

    private void addRange(List<BusyRange> ranges, JsonNode start, JsonNode end) {
        OffsetDateTime startTime = parseTime(start);
        OffsetDateTime endTime = parseTime(end);
        if (startTime != null && endTime != null) {
            ranges.add(new BusyRange(startTime, endTime));
        }
    }

    private OffsetDateTime parseTime(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return OffsetDateTime.ofInstant(java.time.Instant.ofEpochSecond(node.asLong()),
                    java.time.ZoneOffset.ofHours(8));
        }
        String text = node.asText("");
        if (!StringUtils.hasText(text)) {
            return null;
        }
        try {
            if (text.matches("\\d+")) {
                return OffsetDateTime.ofInstant(java.time.Instant.ofEpochSecond(Long.parseLong(text)),
                        java.time.ZoneOffset.ofHours(8));
            }
            return OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        } catch (DateTimeParseException | NumberFormatException e) {
            return null;
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
