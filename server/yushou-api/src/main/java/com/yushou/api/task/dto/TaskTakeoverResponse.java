package com.yushou.api.task.dto;

/**
 * 13.8 人工接管响应。
 */
public record TaskTakeoverResponse(
        String taskId,
        String status,
        boolean takenOverFlag,
        String takenOverByName,
        String takenOverAt) {
}
