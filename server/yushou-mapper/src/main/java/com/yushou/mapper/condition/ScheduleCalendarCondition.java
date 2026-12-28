package com.yushou.mapper.condition;

import java.time.OffsetDateTime;

/**
 * 11.10 日历聚合查询条件：按 start_time ∈ [rangeStart, rangeEnd) 且当前用户可见（本人组织/参会），
 * 包含 ACTIVE 与 CANCELLED（统计口径与 items 一致）。
 */
public record ScheduleCalendarCondition(
        long tenantId,
        long userId,
        String userIdText,
        OffsetDateTime rangeStart,
        OffsetDateTime rangeEnd,
        int limit) {
}
