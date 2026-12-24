package com.yushou.api.storage.dto;

import java.time.LocalDateTime;
import java.util.Map;

/** 导出任务详情（接口设计文档 3.4 ExportTask / 14.5）。 */
public record ExportTaskResponse(
        String exportId,
        String sourceType,
        String sourceId,
        String format,
        String templateId,
        String status,
        String fileId,
        String fileName,
        Long sizeBytes,
        String downloadUrl,
        Map<String, String> error,
        LocalDateTime createdAt,
        LocalDateTime finishedAt) {
}
