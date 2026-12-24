package com.yushou.api.task.dto;

import java.util.Map;

/**
 * 13.1 手工创建任务请求体。
 */
public record CreateTaskRequest(
        String scene,
        String title,
        Map<String, Object> input,
        String conversationId,
        String sourceMessageId) {
}
