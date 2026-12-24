package com.yushou.api.conversation.dto;

/**
 * 9.7 提交回答反馈请求体：feedbackType 必填；DISLIKE/CORRECTION 时 reasonCode 必填；content ≤500；expectedAnswer ≤1000。
 */
public record FeedbackRequest(String feedbackType, String reasonCode, String content, String expectedAnswer) {
}
