package com.yushou.api.modules.feishu.tools;

import com.yushou.api.modules.feishu.port.FeishuCalendarPort;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 16.2 日历四个工具：忙闲查询（读）与创建/更新/取消（写，idempotencyKey 透传端口）。 */
@Component
public class FeishuCalendarToolAdapter implements FeishuToolAdapter {

    private static final String LIST_FREEBUSY = "feishu_calendar_list_freebusy";
    private static final String CREATE_EVENT = "feishu_calendar_create_event";
    private static final String UPDATE_EVENT = "feishu_calendar_update_event";
    private static final String DELETE_EVENT = "feishu_calendar_delete_event";

    private final FeishuCalendarPort calendarPort;

    public FeishuCalendarToolAdapter(FeishuCalendarPort calendarPort) {
        this.calendarPort = calendarPort;
    }

    @Override
    public Set<String> names() {
        return Set.of(LIST_FREEBUSY, CREATE_EVENT, UPDATE_EVENT, DELETE_EVENT);
    }

    @Override
    public FeishuToolResult invoke(String toolName, Map<String, Object> arguments, FeishuToolContext context) {
        return switch (toolName) {
            case LIST_FREEBUSY -> freeBusy(arguments);
            case CREATE_EVENT -> createEvent(arguments);
            case UPDATE_EVENT -> updateEvent(arguments);
            case DELETE_EVENT -> deleteEvent(arguments);
            default -> throw new IllegalArgumentException("unsupported tool: " + toolName);
        };
    }

    private FeishuToolResult freeBusy(Map<String, Object> args) {
        List<String> userIds = FeishuToolArgs.strings(args, "userIds");
        OffsetDateTime start = FeishuToolArgs.requiredTime(args, "startTime");
        OffsetDateTime end = FeishuToolArgs.requiredTime(args, "endTime");
        Map<String, List<FeishuCalendarPort.BusyRange>> busy = calendarPort.listFreeBusy(userIds, start, end);
        Map<String, Object> busyMap = new LinkedHashMap<>();
        if (busy != null) {
            busy.forEach((userId, ranges) -> {
                List<Map<String, Object>> items = new ArrayList<>();
                if (ranges != null) {
                    for (FeishuCalendarPort.BusyRange range : ranges) {
                        items.add(FeishuToolArgs.data("startTime", String.valueOf(range.startTime()),
                                "endTime", String.valueOf(range.endTime())));
                    }
                }
                busyMap.put(userId, items);
            });
        }
        return FeishuToolResult.ok(FeishuToolArgs.data("busyMap", busyMap));
    }

    private FeishuToolResult createEvent(Map<String, Object> args) {
        FeishuCalendarPort.CreatedEvent created = calendarPort.createEvent(
                new FeishuCalendarPort.CreateEventCommand(
                        FeishuToolArgs.string(args, "summary"),
                        FeishuToolArgs.requiredTime(args, "startTime"),
                        FeishuToolArgs.requiredTime(args, "endTime"),
                        FeishuToolArgs.strings(args, "attendeeIds"),
                        FeishuToolArgs.optional(args, "location"),
                        FeishuToolArgs.optional(args, "roomId"),
                        FeishuToolArgs.integers(args, "reminderMinutes"),
                        FeishuToolArgs.string(args, "idempotencyKey")));
        return FeishuToolResult.ok(FeishuToolArgs.data("eventId", created.eventId(),
                "meetingUrl", created.meetingUrl() == null ? "" : created.meetingUrl()));
    }

    private FeishuToolResult updateEvent(Map<String, Object> args) {
        FeishuCalendarPort.UpdatedEvent updated = calendarPort.updateEvent(
                new FeishuCalendarPort.UpdateEventCommand(
                        FeishuToolArgs.string(args, "eventId"),
                        FeishuToolArgs.optional(args, "summary"),
                        FeishuToolArgs.time(args, "startTime"),
                        FeishuToolArgs.time(args, "endTime"),
                        FeishuToolArgs.strings(args, "attendeeIds"),
                        FeishuToolArgs.optional(args, "location"),
                        FeishuToolArgs.integers(args, "reminderMinutes"),
                        FeishuToolArgs.string(args, "idempotencyKey")));
        return FeishuToolResult.ok(FeishuToolArgs.data("eventId", updated.eventId(),
                "updatedFlag", updated.updatedFlag()));
    }

    private FeishuToolResult deleteEvent(Map<String, Object> args) {
        FeishuCalendarPort.DeletedEvent deleted = calendarPort.deleteEvent(
                FeishuToolArgs.string(args, "eventId"), FeishuToolArgs.string(args, "idempotencyKey"));
        return FeishuToolResult.ok(FeishuToolArgs.data("eventId", deleted.eventId(),
                "cancelledFlag", deleted.cancelledFlag()));
    }
}
