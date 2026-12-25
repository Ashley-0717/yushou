package com.yushou.api.storage.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.render.ExportContentRenderer;
import com.yushou.api.storage.service.impl.ExportTaskServiceImpl;
import com.yushou.model.entity.ExportTask;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.ExportTaskMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExportTaskServiceTest {

    private ExportTaskMapper taskMapper;
    private FileObjectMapper fileMapper;
    private FileStorageService storage;
    private ExportContentRenderer renderer;
    private StorageProperties properties;
    private ExportTaskService processor;

    @BeforeEach
    void setUp() {
        taskMapper = mock(ExportTaskMapper.class);
        fileMapper = mock(FileObjectMapper.class);
        storage = mock(FileStorageService.class);
        renderer = mock(ExportContentRenderer.class);
        properties = new StorageProperties();
        properties.setBucket("yushou-prod");
        processor = new ExportTaskServiceImpl(taskMapper, fileMapper, storage, renderer, properties, new ObjectMapper());
    }

    private ExportTask pendingTask() {
        ExportTask task = new ExportTask();
        task.setId(9001L);
        task.setTenantId(1000L);
        task.setUserId(2000L);
        task.setSourceType("TASK_RESULT");
        task.setSourceId(123L);
        task.setFormat("DOCX");
        task.setOptions("{}");
        task.setStatus("PENDING");
        task.setFileName("");
        task.setSizeBytes(0L);
        task.setError("{}");
        return task;
    }

    @Test
    void processSuccessTransitionsStatusAndCreatesExportFile() {
        ExportTask task = pendingTask();
        when(taskMapper.selectById(9001L)).thenReturn(task);
        byte[] content = "hello".getBytes(StandardCharsets.UTF_8);
        when(renderer.render(task)).thenReturn(new ExportContentRenderer.RenderedExport(content, "task-123.docx"));

        processor.process(9001L);

        assertThat(task.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(task.getFileId()).isNotNull();
        assertThat(task.getFileName()).isEqualTo("task-123.docx");
        assertThat(task.getSizeBytes()).isEqualTo(5L);
        assertThat(task.getError()).isEqualTo("{}");
        assertThat(task.getStartedAt()).isNotNull();
        assertThat(task.getFinishedAt()).isNotNull();

        ArgumentCaptor<FileObject> fileCaptor = ArgumentCaptor.forClass(FileObject.class);
        verify(fileMapper).insert(fileCaptor.capture());
        FileObject file = fileCaptor.getValue();
        assertThat(file.getTenantId()).isEqualTo(1000L);
        assertThat(file.getUploaderId()).isEqualTo(2000L);
        assertThat(file.getBizType()).isEqualTo("EXPORT");
        assertThat(file.getName()).isEqualTo("task-123.docx");
        assertThat(file.getMimeType()).startsWith("application/vnd.openxmlformats");
        assertThat(file.getSizeBytes()).isEqualTo(5L);
        assertThat(file.getBucket()).isEqualTo("yushou-prod");
        assertThat(file.getStatus()).isEqualTo("AVAILABLE");
        assertThat(file.getSha256()).isEqualTo("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824");
        assertThat(file.getObjectKey()).isEqualTo("1000/exports/" + java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMM")) + "/9001/task-123.docx");
        verify(storage).put(eq(file.getObjectKey()), any(InputStream.class), eq(5L),
                eq(com.yushou.api.storage.model.ExportFormat.DOCX.contentType()));
        verify(taskMapper, times(2)).updateById(task);
    }

    @Test
    void processRendererFailureMarksTaskFailedWithBizErrorCode() {
        ExportTask task = pendingTask();
        when(taskMapper.selectById(9001L)).thenReturn(task);
        when(renderer.render(task)).thenThrow(BizException.notFound("source not found"));

        processor.process(9001L);

        assertThat(task.getStatus()).isEqualTo("FAILED");
        assertThat(task.getError()).contains("A0420").contains("source not found");
        assertThat(task.getFinishedAt()).isNotNull();
        verify(storage, never()).put(anyString(), any(InputStream.class), anyLong(), anyString());
        verify(fileMapper, never()).insert(any(FileObject.class));
        verify(taskMapper, times(2)).updateById(task);
    }

    @Test
    void processStorageFailureMarksTaskFailedWithB0321() {
        ExportTask task = pendingTask();
        when(taskMapper.selectById(9001L)).thenReturn(task);
        when(renderer.render(task)).thenReturn(new ExportContentRenderer.RenderedExport("hello".getBytes(),
                "task-123.docx"));
        org.mockito.Mockito.doThrow(BizException.of(ErrorCode.STORAGE_FAILED, "disk full"))
                .when(storage).put(anyString(), any(InputStream.class), anyLong(), anyString());

        processor.process(9001L);

        assertThat(task.getStatus()).isEqualTo("FAILED");
        assertThat(task.getError()).contains("B0321");
        verify(fileMapper, never()).insert(any(FileObject.class));
    }

    @Test
    void processIgnoresNonPendingTask() {
        ExportTask task = pendingTask();
        task.setStatus("SUCCEEDED");
        when(taskMapper.selectById(9001L)).thenReturn(task);

        processor.process(9001L);

        verifyNoInteractions(renderer, storage, fileMapper);
        verify(taskMapper, never()).updateById(any(ExportTask.class));
    }

    @Test
    void processMissingTaskDoesNothing() {
        when(taskMapper.selectById(9001L)).thenReturn(null);
        processor.process(9001L);
        verifyNoInteractions(renderer, storage, fileMapper);
    }
}
