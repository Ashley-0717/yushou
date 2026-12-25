package com.yushou.api.modules.feishu.port;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 飞书日历端口（对应 16.2 的 feishu_calendar_* 工具）：11.1/11.2 冲突检测、11.8 忙闲、
 * 11.3/11.6/11.7 确认通过后的日历创建/更新/取消。
 */
public interface FeishuCalendarPort {

    /** 查询用户忙闲；返回 userId → 占用时段（只给时段，不含标题/参会人）。 */
    Map<String, List<BusyRange>> listFreeBusy(List<String> userIds, OffsetDateTime startTime, OffsetDateTime endTime);

    /** 创建日程并发起邀约；idempotencyKey 映射为飞书幂等字段，重复调用不得重复建事件。 */
    CreatedEvent createEvent(CreateEventCommand command);

    /** 更新日程（仅传需要修改的字段）。 */
    UpdatedEvent updateEvent(UpdateEventCommand command);

    /** 取消日程；对已取消事件重复调用应幂等成功。 */
    DeletedEvent deleteEvent(String eventId, String idempotencyKey);

    record BusyRange(OffsetDateTime startTime, OffsetDateTime endTime) {
    }

    record CreateEventCommand(String summary, OffsetDateTime startTime, OffsetDateTime endTime,
                              List<String> attendeeUserIds, String location, String roomId,
                              List<Integer> reminderMinutes, String idempotencyKey) {
    }

    record CreatedEvent(String eventId, String meetingUrl) {
    }

    record UpdateEventCommand(String eventId, String summary, OffsetDateTime startTime, OffsetDateTime endTime,
                              List<String> attendeeUserIds, String location,
                              List<Integer> reminderMinutes, String idempotencyKey) {
    }

    record UpdatedEvent(String eventId, boolean updatedFlag) {
    }

    record DeletedEvent(String eventId, boolean cancelledFlag) {
    }
}
