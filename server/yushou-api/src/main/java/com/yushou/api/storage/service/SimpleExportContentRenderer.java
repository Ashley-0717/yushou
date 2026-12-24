package com.yushou.api.storage.service;

import com.yushou.model.entity.ExportTask;
import com.yushou.api.storage.model.ExportFormat;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 最小导出渲染器：生成 UTF-8 文本摘要（CSV 为合法 CSV，其余格式为占位文本）。
 *
 * <p>TODO 后续迭代：按 sourceType 读取各自业务表，并用 POI/PDF 组件输出对应格式；
 * 当前先打通导出任务状态机、文件落库与下载链路，便于各场景接入时只替换本类。</p>
 */
@Component
public class SimpleExportContentRenderer implements ExportContentRenderer {

    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    @Override
    public RenderedExport render(ExportTask task) {
        ExportFormat format = ExportFormat.parse(task.getFormat());
        String generatedAt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneOffset.UTC).format(Instant.now());
        String sourceId = task.getSourceId() == null ? "" : String.valueOf(task.getSourceId());
        String fileName = task.getSourceType().toLowerCase() + "-"
                + (sourceId.isEmpty() ? "all" : sourceId) + "-"
                + FILE_TIME.format(Instant.now()) + "." + format.extension();

        StringBuilder sb = new StringBuilder();
        if (format == ExportFormat.CSV) {
            sb.append("sourceType,sourceId,format,generatedAt\n");
            sb.append(task.getSourceType()).append(',')
                    .append(sourceId).append(',')
                    .append(task.getFormat()).append(',')
                    .append(generatedAt).append('\n');
        } else {
            sb.append("御助手导出文件（占位内容）\n");
            sb.append("sourceType: ").append(task.getSourceType()).append('\n');
            sb.append("sourceId: ").append(sourceId).append('\n');
            sb.append("format: ").append(task.getFormat()).append('\n');
            sb.append("generatedAt(UTC): ").append(generatedAt).append('\n');
        }
        return new RenderedExport(sb.toString().getBytes(StandardCharsets.UTF_8), fileName);
    }
}
