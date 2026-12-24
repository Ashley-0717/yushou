package com.yushou.api.storage.dto;

/** 创建导出任务响应（HTTP 202）。 */
public record ExportCreateResponse(String exportId, String status) {
}
