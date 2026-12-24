package com.yushou.api.conversation.dto;

/**
 * 9.5 发送消息响应（HTTP 202）：用户消息与助手消息共享同一 taskId。
 */
public record SendMessageResponse(String userMessageId, String assistantMessageId, String taskId, String status) {
}
