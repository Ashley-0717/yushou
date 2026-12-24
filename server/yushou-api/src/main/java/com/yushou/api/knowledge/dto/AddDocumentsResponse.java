package com.yushou.api.knowledge.dto;

import java.util.List;

/**
 * 7.7 添加文档响应（HTTP 202）：切片与向量化任务已创建。
 */
public record AddDocumentsResponse(String taskId, String status, List<String> documentIds) {
}
