package com.yushou.mapper.condition;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 12.1 待办列表 / 12.3 看板查询条件：countList、selectWorkItemList、selectBoardItems 共用同一组
 * 数据范围（view / userId / deptId）与过滤字段。
 *
 * <p>看板只使用数据范围字段，用 {@link #board(long, String, long, Long)} 构造。</p>
 */
public record WorkItemListCondition(
        long tenantId,
        String view,
        long userId,
        Long deptId,
        List<String> statuses,
        String priority,
        Long ownerId,
        OffsetDateTime dueAfter,
        OffsetDateTime dueBefore,
        String keyword,
        String sortBy,
        String sortOrder,
        int limit,
        long offset) {

    /** 12.3 看板查询条件：只填充数据范围字段，不含过滤/排序/分页。 */
    public static WorkItemListCondition board(long tenantId, String view, long userId, Long deptId) {
        return new WorkItemListCondition(tenantId, view, userId, deptId,
                null, null, null, null, null, null, null, null, 0, 0L);
    }

    /** 返回同一组过滤条件下带分页参数的新条件对象。 */
    public WorkItemListCondition withPage(int pageSize, long pageOffset) {
        return new WorkItemListCondition(tenantId, view, userId, deptId, statuses, priority,
                ownerId, dueAfter, dueBefore, keyword, sortBy, sortOrder, pageSize, pageOffset);
    }
}
