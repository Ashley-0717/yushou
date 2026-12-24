package com.yushou.api.conversation.dto;

/**
 * 9.7 提交回答反馈响应。
 */
public record FeedbackResponse(String feedbackId, String messageId, String feedbackType, String createdAt) {
}
