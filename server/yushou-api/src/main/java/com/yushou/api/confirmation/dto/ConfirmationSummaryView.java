package com.yushou.api.confirmation.dto;

import java.util.Map;

/**
 * 13.9 确认单列表项：省略 payload，以 payloadSummary 返回要点。
 */
public record ConfirmationSummaryView(
        String confirmationId,
        String confirmationType,
        String taskId,
        String stepId,
        String title,
        String summary,
        String payloadSummary,
        String riskLevel,
        String status,
        int version,
        String expiresAt,
        Map<String, Object> decision,
        Map<String, Object> executionResult,
        String createdAt,
        String updatedAt,
        /** 业务关联 ID：依次取 payload 的 scheduleId → draftId → workItemId → fileId，无则 "" */
        String relatedId) {
}
