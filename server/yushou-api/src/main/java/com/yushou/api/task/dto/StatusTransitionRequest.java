package com.yushou.api.task.dto;

/**
 * 13.7 任务状态流转请求。
 */
public record StatusTransitionRequest(String targetStatus, String reason) {
}
