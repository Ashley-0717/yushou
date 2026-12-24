package com.yushou.api.task.dto;

/**
 * 13.2 任务列表项 TaskSummary。
 */
public record TaskSummaryView(
        String taskId,
        String title,
        String scene,
        String status,
        int progress,
        String currentStepCode,
        long elapsedMs,
        String createdAt,
        String updatedAt,
        String finishedAt) {
}
