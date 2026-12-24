package com.yushou.api.task.dto;

/**
 * 13.1 手工创建任务响应（HTTP 202）。
 */
public record TaskAcceptedResponse(String taskId, String status) {
}
