package com.yushou.api.storage.model;

/** 导出文件格式（接口设计文档 14.5）。 */
public enum ExportFormat {

    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    PDF("pdf", "application/pdf"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    CSV("csv", "text/csv; charset=UTF-8");

    private final String extension;
    private final String contentType;

    ExportFormat(String extension, String contentType) {
        this.extension = extension;
        this.contentType = contentType;
    }

    public String extension() {
        return extension;
    }

    public String contentType() {
        return contentType;
    }

    public static ExportFormat parse(String value) {
        if (value == null || value.isBlank()) {
            throw com.yushou.common.exception.BizException.paramMissing("format is required");
        }
        try {
            return ExportFormat.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw com.yushou.common.exception.BizException.paramInvalid("unsupported format: " + value);
        }
    }
}
