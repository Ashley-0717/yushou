package com.yushou.api.task.dto;

import java.util.List;

/**
 * 13.5 任务事件时间线响应。
 */
public record TaskEventsResponse(List<TaskEventItem> events, String nextSeq) {
}
