package com.yushou.api.document.service.impl;

import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.document.service.DocumentService;
import com.yushou.api.document.service.DocumentTaskService;
import com.yushou.api.document.service.DocumentParseService;
import com.yushou.api.document.support.DocAuditSupport;
import com.yushou.api.document.render.DraftFileRenderer;
import com.yushou.api.document.dto.ComparisonRequest;
import com.yushou.api.document.dto.DraftRequest;
import com.yushou.api.document.dto.SummaryRequest;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.FileStorageService;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.DocumentSummaryMapper;
import com.yushou.mapper.ExportTaskMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.model.entity.Document;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 第八章文档处理服务层权限校验：
 * 8.1 上传 document:upload；8.2/8.3/8.5 document:read；8.4 删除 document:process；
 * 8.6 摘要 / 8.7 比对 / 8.8 初稿 document:process。缺失权限统一返回 A0301，且不触达业务数据。
 */
class DocumentPermissionTest {

    private static final String TENANT = "100";
    private static final String USER = "200";

    private DocAccessService docAccess;
    private DocumentMapper documentMapper;
    private TaskExecutionService taskExecution;
    private DocumentServiceImpl documentService;
    private DocumentTaskServiceImpl taskService;
    private UserPrincipal user;

    @BeforeEach
    void setUp() {
        docAccess = mock(DocAccessService.class);
        documentMapper = mock(DocumentMapper.class);
        taskExecution = mock(TaskExecutionService.class);
        documentService = new DocumentServiceImpl(docAccess, mock(KbAccessService.class), documentMapper,
                mock(com.yushou.mapper.DocumentChunkMapper.class), mock(DocumentSummaryMapper.class), mock(KnowledgeBaseDocumentMapper.class), mock(FileObjectMapper.class),
                mock(FileStorageService.class), new StorageProperties(), taskExecution,
                mock(DocumentParseService.class), mock(ConfirmationMapper.class),
                mock(DocAuditSupport.class), new ObjectMapper(), mock(ThreadPoolTaskExecutor.class));
        taskService = new DocumentTaskServiceImpl(docAccess, mock(KbAccessService.class), documentMapper,
                mock(DocumentSummaryMapper.class), mock(FileObjectMapper.class), mock(FileStorageService.class),
                new StorageProperties(), taskExecution, mock(ExportTaskMapper.class), mock(DocAuditSupport.class),
                mock(DraftFileRenderer.class), mock(com.yushou.api.document.support.DocumentLlmGenerator.class),
                new ObjectMapper(), mock(ThreadPoolTaskExecutor.class));

        user = new UserPrincipal(USER, TENANT, "300", "林晓彤", "a@example.com",
                Set.of("EMPLOYEE"), Set.of("document:read"), 1);
        when(docAccess.requireUser()).thenReturn(user);
    }

    @AfterEach
    void tearDown() {
        // 无共享状态需要清理（未设置 AuthContext）
    }

    private void deny(String permission) {
        doThrow(new BizException(ErrorCode.FORBIDDEN, "missing permission: " + permission))
                .when(docAccess).requirePermission(any(), eq(permission));
    }

    @Test
    void uploadRequiresDocumentUploadPermission() {
        deny("document:upload");

        assertThatThrownBy(() -> documentService.upload(mock(MultipartFile.class), "L2", null, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((BizException) e).getErrorCode())
                        .isEqualTo("A0301"));
        verify(docAccess).requirePermission(user, "document:upload");
        verifyNoInteractions(documentMapper, taskExecution);
    }

    @Test
    void listRequiresDocumentReadPermission() {
        deny("document:read");

        assertThatThrownBy(() -> documentService.list(null, null, null, null, null, 1, 20, null, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((BizException) e).getErrorCode())
                        .isEqualTo("A0301"));
        verify(docAccess).requirePermission(user, "document:read");
        verifyNoInteractions(documentMapper);
    }

    @Test
    void detailAndParseResultRequireDocumentReadPermission() {
        deny("document:read");

        assertThatThrownBy(() -> documentService.detail("123"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((BizException) e).getErrorCode())
                        .isEqualTo("A0301"));
        assertThatThrownBy(() -> documentService.parseResult("123", null, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((BizException) e).getErrorCode())
                        .isEqualTo("A0301"));
        verifyNoInteractions(documentMapper);
    }

    @Test
    void deleteRequiresDocumentProcessPermission() {
        deny("document:process");

        assertThatThrownBy(() -> documentService.delete("123"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((BizException) e).getErrorCode())
                        .isEqualTo("A0301"));
        verify(docAccess).requirePermission(user, "document:process");
        verifyNoInteractions(documentMapper);
    }

    @Test
    void summarizeCompareDraftRequireDocumentProcessPermission() {
        deny("document:process");

        assertThatThrownBy(() -> taskService.summarize("123", new SummaryRequest("重点", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((BizException) e).getErrorCode())
                        .isEqualTo("A0301"));
        assertThatThrownBy(() -> taskService.compare(new ComparisonRequest(List.of("1", "2"), null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((BizException) e).getErrorCode())
                        .isEqualTo("A0301"));
        assertThatThrownBy(() -> taskService.draft(new DraftRequest("写一份说明", null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((BizException) e).getErrorCode())
                        .isEqualTo("A0301"));
        verifyNoInteractions(documentMapper, taskExecution);
    }

    @Test
    void detailPassesPermissionCheckThenQueriesDocument() {
        when(docAccess.parseId("123", "documentId")).thenReturn(123L);
        when(documentMapper.selectActive(123L, 100L)).thenReturn(null);

        assertThatThrownBy(() -> documentService.detail("123"))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0420");
        verify(docAccess).requirePermission(user, "document:read");
    }

    @Test
    void parseResultMasksL3ContentForSharedKnowledgeBaseViewer() {
        Document doc = new Document();
        doc.setId(123L);
        doc.setTenantId(100L);
        doc.setOwnerId(999L);
        doc.setSensitivityLevel("L3");
        doc.setParseStatus("PARSED");
        doc.setParseBlocks("[{\"blockId\":\"b1\",\"blockType\":\"PARAGRAPH\",\"pageNo\":1,"
                + "\"sectionPath\":\"联系人\",\"text\":\"手机号 13812345678，邮箱 alice@example.com，"
                + "身份证 110101199001011234\"}]");
        when(docAccess.parseId("123", "documentId")).thenReturn(123L);
        when(documentMapper.selectActive(123L, 100L)).thenReturn(doc);
        when(docAccess.requiresSensitivityMask(doc, user)).thenReturn(true);

        var result = documentService.parseResult("123", null, null);

        String text = result.blocks().get(0).text();
        org.assertj.core.api.Assertions.assertThat(text)
                .contains("138****5678")
                .contains("a***@example.com")
                .doesNotContain("13812345678")
                .doesNotContain("alice@example.com")
                .doesNotContain("110101199001011234");
    }

    @Test
    void deleteRejectsSharedKnowledgeBaseReaderWhoIsNotOwnerOrAdmin() {
        Document doc = new Document();
        doc.setId(123L);
        doc.setTenantId(100L);
        doc.setOwnerId(999L);
        when(docAccess.parseId("123", "documentId")).thenReturn(123L);
        when(documentMapper.selectAny(123L, 100L)).thenReturn(doc);
        when(docAccess.canManage(doc, user)).thenReturn(false);

        assertThatThrownBy(() -> documentService.delete("123"))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0302");
    }
}
