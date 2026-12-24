package com.yushou.api.conversation.dto;

import java.util.List;

/**
 * 9.1 创建会话请求体：title ≤50 字可选；primaryScene 场景枚举或 AUTO 可选；knowledgeBaseIds 可选。
 */
public record CreateConversationRequest(String title, String primaryScene, List<String> knowledgeBaseIds) {
}
