package com.yushou.api.task.dto;

import java.util.List;

/**
 * 13.4 任务步骤 TaskStep（3.2）。
 */
public record TaskStepView(
        String stepId,
        String taskId,
        String stepCode,
        String stepName,
        int seq,
        String status,
        String agentCode,
        String confirmationId,
        List<String> toolNames,
        String inputSummary,
        String outputSummary,
        String errorCode,
        String errorMessage,
        String startedAt,
        String finishedAt,
        long elapsedMs) {
}
