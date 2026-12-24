package com.yushou.api.document.dto;

/**
 * 异步任务受理响应（8.6/8.7/8.8 及第九章）：HTTP 202 { taskId, status: CREATED }。
 */
public record TaskAcceptedResponse(String taskId, String status) {
}
