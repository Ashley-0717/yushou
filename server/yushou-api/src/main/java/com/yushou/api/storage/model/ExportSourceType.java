package com.yushou.api.storage.model;

import com.yushou.common.exception.BizException;

import java.util.Set;

/** 导出来源类型、所需读权限与支持的格式（接口设计文档 14.4 / 14.5）。 */
public enum ExportSourceType {

    MEETING_MINUTES("meeting:read", Set.of(ExportFormat.DOCX, ExportFormat.PDF)),
    TASK_RESULT("task:read", Set.of(ExportFormat.DOCX, ExportFormat.PDF, ExportFormat.XLSX)),
    DOCUMENT_DRAFT("document:read", Set.of(ExportFormat.DOCX, ExportFormat.PDF)),
    WORK_ITEM_BOARD("work_item:read", Set.of(ExportFormat.XLSX, ExportFormat.CSV)),
    AUDIT_LOG("audit:export", Set.of(ExportFormat.CSV));

    private final String requiredPermission;
    private final Set<ExportFormat> allowedFormats;

    ExportSourceType(String requiredPermission, Set<ExportFormat> allowedFormats) {
        this.requiredPermission = requiredPermission;
        this.allowedFormats = allowedFormats;
    }

    public String requiredPermission() {
        return requiredPermission;
    }

    public boolean supports(ExportFormat format) {
        return allowedFormats.contains(format);
    }

    public boolean requiresSourceId() {
        return this != AUDIT_LOG;
    }

    public static ExportSourceType parse(String value) {
        if (value == null || value.isBlank()) {
            throw BizException.paramMissing("sourceType is required");
        }
        try {
            return ExportSourceType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BizException.paramInvalid("unsupported sourceType: " + value);
        }
    }
}
