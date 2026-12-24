package com.yushou.api.workbench.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 6.1 GET /api/dashboard/overview 响应 data。
 */
public record OverviewResponse(
        String roleView,
        List<TodayScheduleItem> todaySchedules,
        List<PendingConfirmationItem> pendingConfirmations,
        WorkItemsSummary workItems,
        List<RecentTaskItem> recentTasks,
        int unreadNotificationCount,
        List<QuickSceneItem> quickScenes,
        @JsonInclude(JsonInclude.Include.NON_NULL) DeptMetrics deptMetrics) {
}
