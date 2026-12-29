package com.yushou.api.workbench.dto;

public record WorkItemBrief(
        String workItemId,
        String title,
        String status,
        String priority,
        String dueTime,
        String ownerName,
        Integer version,
        String completedAt) {
}
