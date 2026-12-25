package com.yushou.api.storage.service.impl;

import com.yushou.api.storage.service.ExportTaskService;
import com.yushou.api.storage.service.FileStorageService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.model.entity.ExportTask;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.ExportTaskMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.api.storage.model.ExportFormat;
import com.yushou.api.storage.render.ExportContentRenderer;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.TraceContext;
import com.yushou.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 导出任务异步执行器（接口设计文档 14.4 / 14.5）。
 *
 * <p>状态流转：PENDING → PROCESSING → SUCCEEDED / FAILED；生成文件写入 file_object（bizType=EXPORT）
 * 并回填 export_task.file_id / file_name / size_bytes。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExportTaskServiceImpl implements ExportTaskService {

    private static final DateTimeFormatter MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");

    private final ExportTaskMapper exportTaskMapper;
    private final FileObjectMapper fileObjectMapper;
    private final FileStorageService storageService;
    private final ExportContentRenderer renderer;
    private final StorageProperties properties;
    private final ObjectMapper objectMapper;

    /** 异步入口：手工传递 traceId 到工作线程（接口设计文档 2.13）。 */
    @Override
    @Async("exportExecutor")
    public void processAsync(Long exportId, String traceId) {
        if (traceId != null && !traceId.isBlank()) {
            TraceContext.set(traceId);
        }
        try {
            process(exportId);
        } finally {
            TraceContext.clear();
        }
    }

    /** 可同步调用的执行逻辑，便于单元测试与补偿任务复用。 */
    @Override
    public void process(Long exportId) {
        ExportTask task = exportTaskMapper.selectById(exportId);
        if (task == null || !"PENDING".equals(task.getStatus())) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        task.setStatus("PROCESSING");
        task.setStartedAt(now);
        task.setUpdatedAt(now);
        exportTaskMapper.updateById(task);

        String storedKey = null;
        try {
            ExportContentRenderer.RenderedExport rendered = renderer.render(task);
            ExportFormat format = ExportFormat.parse(task.getFormat());
            long fileId = IdWorker.getId();
            // 导出件对象键规范：{tenantId}/exports/{yyyyMM}/{exportId}/{fileName}
            String objectKey = task.getTenantId() + "/exports/" + now.format(MONTH_FORMATTER)
                    + "/" + task.getId() + "/" + rendered.fileName();
            String sha256 = sha256(rendered.content());

            try (InputStream in = new ByteArrayInputStream(rendered.content())) {
                storageService.put(objectKey, in, rendered.content().length, format.contentType());
            }
            storedKey = objectKey;

            FileObject file = new FileObject();
            file.setId(fileId);
            file.setTenantId(task.getTenantId());
            file.setUploaderId(task.getUserId());
            file.setBizType("EXPORT");
            file.setName(rendered.fileName());
            file.setMimeType(format.contentType());
            file.setSizeBytes((long) rendered.content().length);
            file.setSha256(sha256);
            file.setBucket(properties.getBucket());
            file.setObjectKey(objectKey);
            file.setStatus("AVAILABLE");
            file.setCreatedAt(now);
            file.setUpdatedAt(now);
            fileObjectMapper.insert(file);

            task.setStatus("SUCCEEDED");
            task.setFileId(fileId);
            task.setFileName(rendered.fileName());
            task.setSizeBytes((long) rendered.content().length);
            task.setError("{}");
            task.setFinishedAt(now);
            task.setUpdatedAt(now);
            exportTaskMapper.updateById(task);
            log.info("export task succeeded: exportId={}, fileId={}, sizeBytes={}",
                    exportId, fileId, rendered.content().length);
        } catch (BizException e) {
            log.warn("export task failed: exportId={}, code={}, msg={}", exportId, e.getErrorCode(), e.getMessage());
            cleanupQuietly(storedKey);
            markFailed(task, e.getErrorCode(), e.getMessage(), now);
        } catch (Exception e) {
            log.error("export task failed unexpectedly: exportId={}", exportId, e);
            cleanupQuietly(storedKey);
            markFailed(task, ErrorCode.STORAGE_FAILED.getCode(), "failed to generate export file", now);
        }
    }

    private void markFailed(ExportTask task, String errorCode, String errorMessage, OffsetDateTime now) {
        Map<String, String> error = new LinkedHashMap<>();
        error.put("errorCode", errorCode);
        error.put("errorMessage", errorMessage == null ? "" : errorMessage);
        try {
            task.setError(objectMapper.writeValueAsString(error));
        } catch (Exception e) {
            task.setError("{}");
        }
        task.setStatus("FAILED");
        task.setFinishedAt(now);
        task.setUpdatedAt(now);
        exportTaskMapper.updateById(task);
    }

    private void cleanupQuietly(String objectKey) {
        if (objectKey != null) {
            try {
                storageService.delete(objectKey);
            } catch (Exception ignored) {
                // 补偿失败不覆盖原始错误
            }
        }
    }

    private static String sha256(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
