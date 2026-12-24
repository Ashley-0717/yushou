package com.yushou.api.workbench.dto;

/**
 * 仅主管/管理者视图返回；deptTaskCompletionRate 为 DecimalString（如 "0.9523"）。
 */
public record DeptMetrics(
        String deptTaskCompletionRate,
        long overdueCount,
        long activeTaskCount,
        long memberCount) {
}
