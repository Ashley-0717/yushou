package com.yushou.api.confirmation.dto;

import java.util.Map;

/**
 * 13.10 确认单全量对象 Confirmation（3.3）。
 */
public record ConfirmationView(
        String confirmationId,
        String confirmationType,
        String taskId,
        String stepId,
        String title,
        String summary,
        Map<String, Object> payload,
        String riskLevel,
        String status,
        int version,
        String expiresAt,
        Map<String, Object> decision,
        Map<String, Object> executionResult,
        String createdAt,
        String updatedAt) {
}
