package com.yushou.api.storage.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.PermissionProvider;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.dto.ExportCreateRequest;
import com.yushou.api.storage.dto.ExportCreateResponse;
import com.yushou.api.storage.dto.ExportTaskResponse;
import com.yushou.api.storage.service.impl.ExportServiceImpl;
import com.yushou.model.entity.ExportTask;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.ExportTaskMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExportServiceTest {

    private static final long TENANT = 1000L;
    private static final long USER = 2000L;

    private ExportTaskMapper taskMapper;
    private FileObjectMapper fileMapper;
    private FileStorageService storage;
    private ExportTaskService processor;
    private StorageProperties properties;
    private ObjectMapper objectMapper;
    @SuppressWarnings("unchecked")
    private ObjectProvider<PermissionProvider> permissionProvider;
    private AuditService auditService;
    private ExportService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        taskMapper = mock(ExportTaskMapper.class);
        fileMapper = mock(FileObjectMapper.class);
        storage = mock(FileStorageService.class);
        processor = mock(ExportTaskService.class);
        permissionProvider = mock(ObjectProvider.class);
        properties = new StorageProperties();
        properties.setDownloadUrlTtlSeconds(600);
        objectMapper = new ObjectMapper();
        auditService = mock(AuditService.class);
        service = new ExportServiceImpl(taskMapper, fileMapper, storage, processor, properties, objectMapper,
                permissionProvider, auditService);
        login(Set.of("meeting:read", "task:read", "document:read", "work_item:read", "export:create", "audit:export"));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private void login(Set<String> permissions) {
        AuthContext.set(new UserPrincipal(String.valueOf(USER), String.valueOf(TENANT), "",
                "林晓彤", "a@example.com", Set.of("EMPLOYEE"), permissions, 0));
    }

    private ExportCreateRequest request(String sourceType, String sourceId, String format) {
        ExportCreateRequest req = new ExportCreateRequest();
        req.setSourceType(sourceType);
        req.setSourceId(sourceId);
        req.setFormat(format);
        return req;
    }

    private ExportTask task(String status) {
        ExportTask task = new ExportTask();
        task.setId(9001L);
        task.setTenantId(TENANT);
        task.setUserId(USER);
        task.setSourceType("TASK_RESULT");
        task.setSourceId(123L);
        task.setFormat("XLSX");
        task.setOptions("{}");
        task.setStatus(status);
        task.setFileName("");
        task.setSizeBytes(0L);
        task.setError("{}");
        task.setCreatedAt(OffsetDateTime.of(2026, 12, 24, 2, 0, 0, 0, ZoneOffset.UTC));
        task.setUpdatedAt(task.getCreatedAt());
        return task;
    }

    @Test
    void createPersistsPendingTaskAndDispatchesAsync() {
        ExportCreateRequest req = request("MEETING_MINUTES", "555", "DOCX");
        req.setOptions(Map.of("k", "v"));

        ExportCreateResponse response = service.create(req);

        assertThat(response.exportId()).isNotBlank();
        assertThat(response.status()).isEqualTo("PENDING");
        ArgumentCaptor<ExportTask> captor = ArgumentCaptor.forClass(ExportTask.class);
        verify(taskMapper).insert(captor.capture());
        ExportTask saved = captor.getValue();
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getTenantId()).isEqualTo(TENANT);
        assertThat(saved.getUserId()).isEqualTo(USER);
        assertThat(saved.getSourceType()).isEqualTo("MEETING_MINUTES");
        assertThat(saved.getSourceId()).isEqualTo(555L);
        assertThat(saved.getFormat()).isEqualTo("DOCX");
        assertThat(saved.getOptions()).isEqualTo("{\"k\":\"v\"}");
        assertThat(saved.getStatus()).isEqualTo("PENDING");
        assertThat(saved.getError()).isEqualTo("{}");
        verify(processor).processAsync(eq(saved.getId()), isNull());
    }

    @Test
    void createValidatesFormatMatrixAndSourceIdAndTemplate() {
        assertThatThrownBy(() -> service.create(request("MEETING_MINUTES", "1", "XLSX")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");

        assertThatThrownBy(() -> service.create(request("TASK_RESULT", null, "XLSX")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0401");

        assertThatThrownBy(() -> service.create(request("TASK_RESULT", "abc", "XLSX")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");

        ExportCreateRequest withTemplate = request("WORK_ITEM_BOARD", "1", "XLSX");
        withTemplate.setTemplateId("88");
        assertThatThrownBy(() -> service.create(withTemplate))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");

        verifyNoInteractions(taskMapper, processor);
    }

    @Test
    void createChecksSourcePermission() {
        login(Set.of("task:read", "export:create"));
        assertThatThrownBy(() -> service.create(request("MEETING_MINUTES", "1", "DOCX")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0301");

        // AUDIT_LOG 即使没有 sourceId，也必须有 audit:export
        assertThatThrownBy(() -> service.create(request("AUDIT_LOG", null, "CSV")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0301");
        verifyNoInteractions(taskMapper, processor);
    }

    @Test
    void createRequiresExportCreatePermissionExceptAuditLog() {
        // 有业务读权限但没有「创建导出」权限（export:create）不可导出文件
        login(Set.of("task:read", "document:read"));
        assertThatThrownBy(() -> service.create(request("TASK_RESULT", "123", "XLSX")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0301");
        assertThatThrownBy(() -> service.create(request("DOCUMENT_DRAFT", "123", "DOCX")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0301");
        verifyNoInteractions(taskMapper, processor);

        // 安全审计员仅持有 audit:export 时可导出审计日志
        login(Set.of("audit:export"));
        ExportCreateResponse audit = service.create(request("AUDIT_LOG", null, "CSV"));
        assertThat(audit.status()).isEqualTo("PENDING");
        verify(taskMapper).insert(any(ExportTask.class));
        verify(processor).processAsync(anyLong(), isNull());
        verify(auditService).record(any(), eq(TENANT), eq(USER), eq("AUDIT_EXPORT"), eq("audit_log"),
                any(), any(), anyLong());
    }

    @Test
    void permissionProviderOverridesJwtPermissions() {
        login(Set.of());
        PermissionProvider provider = mock(PermissionProvider.class);
        when(provider.permissionsOf(any())).thenReturn(Set.of("task:read", "export:create"));
        when(permissionProvider.getIfAvailable()).thenReturn(provider);

        ExportCreateResponse response = service.create(request("TASK_RESULT", "123", "XLSX"));
        assertThat(response.status()).isEqualTo("PENDING");
        verify(taskMapper).insert(any(ExportTask.class));
    }

    @Test
    void getReturnsDetailAndDownloadUrlForInitiator() {
        ExportTask task = task("SUCCEEDED");
        task.setFileId(777L);
        task.setFileName("task-123.xlsx");
        task.setSizeBytes(2048L);
        task.setFinishedAt(OffsetDateTime.of(2026, 12, 24, 2, 0, 5, 0, ZoneOffset.UTC));
        when(taskMapper.selectById(9001L)).thenReturn(task);
        FileObject file = new FileObject();
        file.setId(777L);
        file.setName("task-123.xlsx");
        file.setObjectKey("1000/202612/777");
        when(fileMapper.selectById(777L)).thenReturn(file);
        when(storage.createDownloadUrl(eq(777L), eq("1000/202612/777"), eq("task-123.xlsx"),
                eq(Duration.ofSeconds(600)))).thenReturn("https://example.com/signed");

        ExportTaskResponse response = service.get(9001L);

        assertThat(response.exportId()).isEqualTo("9001");
        assertThat(response.sourceId()).isEqualTo("123");
        assertThat(response.fileId()).isEqualTo("777");
        assertThat(response.status()).isEqualTo("SUCCEEDED");
        assertThat(response.downloadUrl()).isEqualTo("https://example.com/signed");
        assertThat(response.error()).isEmpty();
        assertThat(response.createdAt()).isEqualTo(LocalDateTime.of(2026, 12, 24, 2, 0, 0));
        assertThat(response.finishedAt()).isEqualTo(LocalDateTime.of(2026, 12, 24, 2, 0, 5));
    }

    @Test
    void getRejectsNonInitiatorCrossTenantAndNotFound() {
        when(taskMapper.selectById(404L)).thenReturn(null);
        assertThatThrownBy(() -> service.get(404L))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0420");

        ExportTask otherUser = task("PENDING");
        otherUser.setUserId(USER + 1);
        when(taskMapper.selectById(9001L)).thenReturn(otherUser);
        assertThatThrownBy(() -> service.get(9001L))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0302");

        ExportTask otherTenant = task("PENDING");
        otherTenant.setTenantId(TENANT + 1);
        when(taskMapper.selectById(9002L)).thenReturn(otherTenant);
        assertThatThrownBy(() -> service.get(9002L))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0303");
    }

    @Test
    void getFailedTaskReturnsErrorMapAndEmptyDownloadUrl() {
        ExportTask task = task("FAILED");
        task.setError("{\"errorCode\":\"B0321\",\"errorMessage\":\"failed to generate export file\"}");
        when(taskMapper.selectById(9001L)).thenReturn(task);

        ExportTaskResponse response = service.get(9001L);
        assertThat(response.status()).isEqualTo("FAILED");
        assertThat(response.downloadUrl()).isEmpty();
        assertThat(response.error()).containsEntry("errorCode", "B0321");
        verify(storage, never()).createDownloadUrl(anyLong(), any(), any(), any());
    }

    @Test
    void getAuditLogTaskRequiresAuditExportPermission() {
        ExportTask task = task("PENDING");
        task.setSourceType("AUDIT_LOG");
        task.setSourceId(null);
        task.setFormat("CSV");
        when(taskMapper.selectById(9001L)).thenReturn(task);
        login(Set.of("task:read"));

        assertThatThrownBy(() -> service.get(9001L))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0301");
    }
}
