package com.yushou.api.workbench.dto;

import java.util.List;

public record WorkItemsSummary(
        long pendingCount,
        long dueTodayCount,
        long overdueCount,
        List<WorkItemBrief> topItems,
        List<WorkItemBrief> completedToday) {
}
