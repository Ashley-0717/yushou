package com.yushou.api.workbench.dto;

public record RecentTaskItem(
        String taskId,
        String title,
        String scene,
        String status,
        String updatedAt,
        long elapsedMs) {
}
