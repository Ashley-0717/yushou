package com.yushou.api.storage.service.impl;

import com.yushou.api.storage.service.ExportService;
import com.yushou.api.storage.service.ExportTaskService;
import com.yushou.api.storage.service.FileStorageService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.PermissionProvider;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.dto.ExportCreateRequest;
import com.yushou.api.storage.dto.ExportCreateResponse;
import com.yushou.api.storage.dto.ExportTaskResponse;
import com.yushou.model.entity.ExportTask;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.ExportTaskMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.api.storage.model.ExportFormat;
import com.yushou.api.storage.model.ExportSourceType;
import com.yushou.api.storage.support.StorageAuthSupport;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.TraceContext;
import com.yushou.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 导出任务服务（接口设计文档 14.4 / 14.5）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExportServiceImpl implements ExportService {

    private static final Set<ExportSourceType> TEMPLATE_SUPPORTED =
            Set.of(ExportSourceType.MEETING_MINUTES, ExportSourceType.DOCUMENT_DRAFT);
    private static final String EXPORT_CREATE_PERMISSION = "export:create";

    private final ExportTaskMapper exportTaskMapper;
    private final FileObjectMapper fileObjectMapper;
    private final FileStorageService storageService;
    private final ExportTaskService exportTaskService;
    private final StorageProperties properties;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<PermissionProvider> permissionProvider;
    private final AuditService auditService;

    /** 14.4 创建导出任务：校验来源/格式/权限 → 落 PENDING 任务 → 异步执行 → 返回 202。 */
    @Override
    public ExportCreateResponse create(ExportCreateRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = StorageAuthSupport.tenantId(principal.tenantId());
        long userId = StorageAuthSupport.userId(principal.userId());
        if (request == null) {
            throw BizException.paramMissing("request body is required");
        }
        ExportSourceType sourceType = ExportSourceType.parse(request.getSourceType());
        ExportFormat format = ExportFormat.parse(request.getFormat());
        if (!sourceType.supports(format)) {
            throw BizException.paramInvalid("format " + format.name() + " is not supported for " + sourceType.name());
        }

        Long sourceId = null;
        if (sourceType.requiresSourceId()) {
            if (request.getSourceId() == null || request.getSourceId().isBlank()) {
                throw BizException.paramMissing("sourceId is required for " + sourceType.name());
            }
            sourceId = parseLong(request.getSourceId(), "sourceId");
        }
        Long templateId = null;
        if (request.getTemplateId() != null && !request.getTemplateId().isBlank()) {
            if (!TEMPLATE_SUPPORTED.contains(sourceType)) {
                throw BizException.paramInvalid("templateId is not supported for " + sourceType.name());
            }
            templateId = parseLong(request.getTemplateId(), "templateId");
        }

        Set<String> permissions = permissionsOf(principal);
        // 导出文件需持有「创建导出」权限（export:create）；审计日志导出由安全审计员通过 audit:export 独立授权
        if (sourceType != ExportSourceType.AUDIT_LOG && !permissions.contains(EXPORT_CREATE_PERMISSION)) {
            throw BizException.of(ErrorCode.FORBIDDEN, "missing permission: " + EXPORT_CREATE_PERMISSION);
        }
        String requiredPermission = sourceType.requiredPermission();
        if (!permissions.contains(requiredPermission)) {
            throw BizException.of(ErrorCode.FORBIDDEN, "missing permission: " + requiredPermission);
        }

        String optionsJson = toJson(request.getOptions());
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ExportTask task = new ExportTask();
        task.setId(IdWorker.getId());
        task.setTenantId(tenantId);
        task.setUserId(userId);
        task.setSourceType(sourceType.name());
        task.setSourceId(sourceId);
        task.setFormat(format.name());
        task.setTemplateId(templateId);
        task.setOptions(optionsJson);
        task.setStatus("PENDING");
        task.setFileName("");
        task.setSizeBytes(0L);
        task.setError("{}");
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        exportTaskMapper.insert(task);
        if (sourceType == ExportSourceType.AUDIT_LOG) {
            auditService.record(principal, tenantId, userId, "AUDIT_EXPORT", "audit_log",
                    String.valueOf(task.getId()), optionsJson, task.getId());
        }

        exportTaskService.processAsync(task.getId(), TraceContext.current());
        return new ExportCreateResponse(String.valueOf(task.getId()), task.getStatus());
    }

    /** 14.5 查询导出任务：仅发起人；AUDIT_LOG 还需 audit:export。 */
    @Override
    public ExportTaskResponse get(Long exportId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = StorageAuthSupport.tenantId(principal.tenantId());
        long userId = StorageAuthSupport.userId(principal.userId());
        ExportTask task = exportTaskMapper.selectById(exportId);
        if (task == null) {
            throw BizException.notFound("export task not found: " + exportId);
        }
        if (!Objects.equals(task.getTenantId(), tenantId)) {
            throw BizException.of(ErrorCode.CROSS_TENANT, "export task belongs to another tenant");
        }
        if (!Objects.equals(task.getUserId(), userId)) {
            throw BizException.dataForbidden("only the initiator can view export task: " + exportId);
        }
        if (ExportSourceType.AUDIT_LOG.name().equals(task.getSourceType())) {
            String requiredPermission = ExportSourceType.AUDIT_LOG.requiredPermission();
            if (!permissionsOf(principal).contains(requiredPermission)) {
                throw BizException.of(ErrorCode.FORBIDDEN, "missing permission: " + requiredPermission);
            }
        }

        String downloadUrl = "";
        if ("SUCCEEDED".equals(task.getStatus()) && task.getFileId() != null) {
            FileObject file = fileObjectMapper.selectById(task.getFileId());
            if (file != null && file.getDeletedAt() == null) {
                downloadUrl = storageService.createDownloadUrl(file.getId(), file.getObjectKey(),
                        task.getFileName() == null || task.getFileName().isBlank() ? file.getName() : task.getFileName(),
                        Duration.ofSeconds(properties.getDownloadUrlTtlSeconds()));
            }
        }
        return new ExportTaskResponse(
                String.valueOf(task.getId()),
                task.getSourceType(),
                task.getSourceId() == null ? "" : String.valueOf(task.getSourceId()),
                task.getFormat(),
                task.getTemplateId() == null ? "" : String.valueOf(task.getTemplateId()),
                task.getStatus(),
                task.getFileId() == null ? "" : String.valueOf(task.getFileId()),
                task.getFileName() == null ? "" : task.getFileName(),
                task.getSizeBytes() == null ? 0L : task.getSizeBytes(),
                downloadUrl,
                parseError(task.getError()),
                toUtcLocal(task.getCreatedAt()),
                toUtcLocal(task.getFinishedAt()));
    }

    private Set<String> permissionsOf(UserPrincipal principal) {
        PermissionProvider provider = permissionProvider.getIfAvailable();
        if (provider != null) {
            Set<String> resolved = provider.permissionsOf(principal);
            if (resolved != null) {
                return resolved;
            }
        }
        return principal.permissions();
    }

    private String toJson(Map<String, Object> options) {
        if (options == null || options.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(options);
        } catch (Exception e) {
            throw BizException.paramInvalid("options is not valid JSON object");
        }
    }

    private Map<String, String> parseError(String errorJson) {
        if (errorJson == null || errorJson.isBlank() || "{}".equals(errorJson.trim())) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(errorJson, new TypeReference<Map<String, String>>() {
            });
        } catch (Exception e) {
            log.warn("parse export error json failed: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    private static Long parseLong(String value, String field) {
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            throw BizException.paramInvalid(field + " must be a numeric string");
        }
    }

    private static java.time.LocalDateTime toUtcLocal(OffsetDateTime time) {
        return time == null ? null : time.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
