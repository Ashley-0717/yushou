package com.yushou.mapper.condition;

import java.time.OffsetDateTime;

/**
 * 11.4 日程列表查询条件（allScope=true 时可见租户内全部 ACTIVE 日程）：{@code ScheduleMapper.countVisible} 与 {@code selectVisiblePage} 共用，
 * 范围固定为与 [rangeStart, rangeEnd) 有交集的 ACTIVE 日程。
 */
public record ScheduleListCondition(
        long tenantId,
        long userId,
        String userIdText,
        boolean allScope,
        OffsetDateTime rangeStart,
        OffsetDateTime rangeEnd,
        boolean asc,
        int limit,
        long offset) {

    /** 返回同一组过滤条件下带分页参数的新条件对象。 */
    public ScheduleListCondition withPage(int pageSize, long pageOffset) {
        return new ScheduleListCondition(tenantId, userId, userIdText, allScope, rangeStart, rangeEnd,
                asc, pageSize, pageOffset);
    }
}
