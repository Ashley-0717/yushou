package com.yushou.api.storage.service;

import com.yushou.model.entity.ExportTask;

/**
 * 导出文件内容渲染扩展点。
 *
 * <p>当前 {@link SimpleExportContentRenderer} 为最小占位实现；后续接入会议纪要、
 * 任务结果、文档草稿等模块后，按 format 生成真正可打开的 DOCX/PDF/XLSX/CSV。</p>
 */
@FunctionalInterface
public interface ExportContentRenderer {

    RenderedExport render(ExportTask task);

    record RenderedExport(byte[] content, String fileName) {
    }
}
