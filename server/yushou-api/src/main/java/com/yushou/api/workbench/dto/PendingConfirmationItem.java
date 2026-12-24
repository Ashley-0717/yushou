package com.yushou.api.workbench.dto;

public record PendingConfirmationItem(
        String confirmationId,
        String confirmationType,
        String title,
        String expiresAt,
        String taskId) {
}
