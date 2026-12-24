package com.yushou.api.task.dto;

import java.util.List;
import java.util.Map;

/**
 * 13.3 任务详情 TaskDetail（3.2）。
 */
public record TaskDetailView(
        String taskId,
        String scene,
        String title,
        String status,
        String conversationId,
        String sourceMessageId,
        Map<String, Object> input,
        String resultSummary,
        Map<String, Object> outputRefs,
        Map<String, Object> error,
        List<String> agentCodes,
        int progress,
        String currentStepCode,
        boolean takenOverFlag,
        String takenOverByName,
        String takenOverAt,
        long elapsedMs,
        String createdAt,
        String updatedAt,
        String finishedAt) {
}
