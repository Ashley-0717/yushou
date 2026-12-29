package com.yushou.api.document.dto;

import java.util.List;
import java.util.Map;

/**
 * 8.6 文档最新 AI 摘要（详情弹窗按需查询）：
 * 无摘要且未生成时 hasSummary=false、generating=false 且其余字段为空；
 * 摘要任务进行中时 generating=true 并返回 generatingTaskId，便于刷新页面后继续轮询。
 */
public record DocumentSummaryDetailView(
        String documentId,
        boolean hasSummary,
        String summary,
        List<Map<String, Object>> citations,
        String focus,
        String templateId,
        String taskId,
        boolean generating,
        String generatingTaskId,
        String createdAt,
        String updatedAt) {

    public static DocumentSummaryDetailView empty(String documentId) {
        return new DocumentSummaryDetailView(documentId, false, "", List.of(), "", "", "", false, "", "", "");
    }
}
