package com.yushou.api.task.dto;

/**
 * 13.5 任务事件时间线条目（仅摘要，不含模型原文）。
 */
public record TaskEventItem(
        String eventSeq,
        String eventType,
        String title,
        String detailSummary,
        String status,
        String occurredAt) {
}
