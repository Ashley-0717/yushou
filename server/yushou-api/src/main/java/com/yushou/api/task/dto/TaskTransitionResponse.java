package com.yushou.api.task.dto;

/**
 * 13.7 任务状态流转响应。
 */
public record TaskTransitionResponse(String taskId, String status, String updatedAt) {
}
