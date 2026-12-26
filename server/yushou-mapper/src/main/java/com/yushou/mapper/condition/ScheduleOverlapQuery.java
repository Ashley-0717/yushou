package com.yushou.mapper.condition;

import java.time.OffsetDateTime;
import java.util.Collection;

/**
 * 11.1 / 11.2 / 11.6 / 11.8 冲突检测查询条件：
 * 指定用户集合在 [startTime, endTime) 内的 ACTIVE 日程（本人组织或参会），可排除自身日程。
 *
 * @param userIds           仅数字 userId 字符串（调用方已过滤）
 * @param excludeScheduleId 修改日程时排除自身，可空
 */
public record ScheduleOverlapQuery(
        long tenantId,
        Collection<String> userIds,
        Long excludeScheduleId,
        OffsetDateTime startTime,
        OffsetDateTime endTime) {
}
