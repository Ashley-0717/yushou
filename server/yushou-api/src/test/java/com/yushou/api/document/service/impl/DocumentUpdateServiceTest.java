package com.yushou.api.document.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.document.dto.UpdateDocumentRequest;
import com.yushou.api.document.dto.DocumentView;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.document.service.DocumentParseService;
import com.yushou.api.document.support.DocAuditSupport;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.FileStorageService;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.DocumentSummaryMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 8.3.1 修改文档信息：文档所有者/租户管理员/知识库管理者可改名称与密级，乐观锁冲突 A0430，
 * 密级变更同步重算切片密级。
 */
class DocumentUpdateServiceTest {

    private static final long TENANT_ID = 100L;
    private static final long DOC_ID = 123L;
    private static final long OWNER_ID = 200L;

    private DocAccessService docAccess;
    private KbAccessService kbAccess;
    private DocumentMapper documentMapper;
    private DocumentChunkMapper chunkMapper;
    private KnowledgeBaseDocumentMapper linkMapper;
    private DocAuditSupport audit;
    private DocumentServiceImpl documentService;
    private UserPrincipal user;

    @BeforeEach
    void setUp() {
        docAccess = mock(DocAccessService.class);
        kbAccess = mock(KbAccessService.class);
        documentMapper = mock(DocumentMapper.class);
        chunkMapper = mock(DocumentChunkMapper.class);
        linkMapper = mock(KnowledgeBaseDocumentMapper.class);
        audit = mock(DocAuditSupport.class);
        documentService = new DocumentServiceImpl(docAccess, kbAccess, documentMapper, chunkMapper,
                mock(DocumentSummaryMapper.class), linkMapper, mock(FileObjectMapper.class),
                mock(FileStorageService.class), new StorageProperties(), mock(TaskExecutionService.class),
                mock(DocumentParseService.class), mock(ConfirmationMapper.class), audit,
                new ObjectMapper(), mock(ThreadPoolTaskExecutor.class));
        user = new UserPrincipal(String.valueOf(OWNER_ID), String.valueOf(TENANT_ID), "300", "林晓彤",
                "a@example.com", Set.of("EMPLOYEE"), Set.of("document:process"), 1);
        when(docAccess.requireUser()).thenReturn(user);
        when(docAccess.parseId("123", "documentId")).thenReturn(DOC_ID);
        when(kbAccess.hasPermission(any(), anyString())).thenReturn(false);
        when(linkMapper.selectKbIdsForDocuments(anyLong(), any())).thenReturn(List.of());
    }

    private Document doc(String name, String sensitivity, int version, long ownerId) {
        Document doc = new Document();
        doc.setId(DOC_ID);
        doc.setTenantId(TENANT_ID);
        doc.setFileId(900L);
        doc.setName(name);
        doc.setFileType("DOCX");
        doc.setSizeBytes(1024L);
        doc.setSensitivityLevel(sensitivity);
        doc.setParseStatus("PARSED");
        doc.setIndexStatus("INDEXED");
        doc.setChunkCount(12);
        doc.setPageCount(3);
        doc.setOwnerId(ownerId);
        doc.setOwnerName("林晓彤");
        doc.setVersion(version);
        return doc;
    }

    @Test
    void ownerUpdatesNameAndSensitivityAndSyncsChunks() {
        Document current = doc("旧名称.docx", "L2", 3, OWNER_ID);
        Document saved = doc("新名称.docx", "L3", 4, OWNER_ID);
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(current, saved);
        when(docAccess.canManage(current, user)).thenReturn(true);
        when(documentMapper.updateMetaWithVersion(DOC_ID, TENANT_ID, "新名称.docx", "L3", 3)).thenReturn(1);

        DocumentView view = documentService.update("123", new UpdateDocumentRequest(" 新名称.docx ", "l3", 3));

        assertThat(view.name()).isEqualTo("新名称.docx");
        assertThat(view.sensitivityLevel()).isEqualTo("L3");
        assertThat(view.version()).isEqualTo(4);
        verify(chunkMapper).updateSensitivityByDocument(TENANT_ID, DOC_ID);
        ArgumentCaptor<String> action = ArgumentCaptor.forClass(String.class);
        verify(audit).record(eq(user), eq(TENANT_ID), eq(OWNER_ID), action.capture(), eq("DOCUMENT"),
                eq(String.valueOf(DOC_ID)), anyString());
        assertThat(action.getValue()).isEqualTo("DOCUMENT_UPDATE");
    }

    @Test
    void unchangedSensitivityDoesNotResyncChunks() {
        Document current = doc("旧名称.docx", "L2", 3, OWNER_ID);
        Document saved = doc("改名后的文档.docx", "L2", 4, OWNER_ID);
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(current, saved);
        when(docAccess.canManage(current, user)).thenReturn(true);
        when(documentMapper.updateMetaWithVersion(DOC_ID, TENANT_ID, "改名后的文档.docx", "L2", 3)).thenReturn(1);

        DocumentView view = documentService.update("123", new UpdateDocumentRequest("改名后的文档.docx", "L2", 3));

        assertThat(view.name()).isEqualTo("改名后的文档.docx");
        verify(chunkMapper, never()).updateSensitivityByDocument(anyLong(), anyLong());
    }

    @Test
    void kbManagerCanEditDocumentInManagedLibrary() {
        Document current = doc("部门文档.docx", "L2", 1, 999L);
        Document saved = doc("部门文档.docx", "L3", 2, 999L);
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(555L);
        kb.setTenantId(TENANT_ID);
        kb.setOwnerId(888L);
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(current, saved);
        when(docAccess.canManage(current, user)).thenReturn(false);
        when(kbAccess.hasPermission(user, KbAccessService.PERM_MANAGE)).thenReturn(true);
        when(linkMapper.selectActiveKbIdsByDocument(TENANT_ID, DOC_ID)).thenReturn(List.of(555L));
        when(kbAccess.requireKb(TENANT_ID, 555L)).thenReturn(kb);
        when(kbAccess.canRead(kb, user)).thenReturn(true);
        when(documentMapper.updateMetaWithVersion(DOC_ID, TENANT_ID, "部门文档.docx", "L3", 1)).thenReturn(1);

        DocumentView view = documentService.update("123", new UpdateDocumentRequest(null, "L3", 1));

        assertThat(view.sensitivityLevel()).isEqualTo("L3");
        verify(chunkMapper).updateSensitivityByDocument(TENANT_ID, DOC_ID);
    }

    @Test
    void sharedReaderWithoutManagePermissionIsForbidden() {
        Document current = doc("共享文档.docx", "L2", 1, 999L);
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(current);
        when(docAccess.canManage(current, user)).thenReturn(false);

        assertThatThrownBy(() -> documentService.update("123", new UpdateDocumentRequest("改名.docx", null, 1)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0302"));
        verify(documentMapper, never()).updateMetaWithVersion(anyLong(), anyLong(), anyString(), anyString(), eq(1));
    }

    @Test
    void versionConflictReturnsA0430() {
        Document current = doc("文档.docx", "L2", 3, OWNER_ID);
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(current);
        when(docAccess.canManage(current, user)).thenReturn(true);
        when(documentMapper.updateMetaWithVersion(DOC_ID, TENANT_ID, "文档.docx", "L2", 3)).thenReturn(0);

        assertThatThrownBy(() -> documentService.update("123", new UpdateDocumentRequest("文档.docx", null, 3)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_CONFLICT.getCode()));
        verify(chunkMapper, never()).updateSensitivityByDocument(anyLong(), anyLong());
    }

    @Test
    void blankNameAndMissingVersionAreRejected() {
        Document current = doc("文档.docx", "L2", 3, OWNER_ID);
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(current);
        when(docAccess.canManage(current, user)).thenReturn(true);

        assertThatThrownBy(() -> documentService.update("123", new UpdateDocumentRequest("   ", null, 3)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0401"));
        assertThatThrownBy(() -> documentService.update("123", new UpdateDocumentRequest("新名称.docx", null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0401"));
        verify(documentMapper, never()).updateMetaWithVersion(anyLong(), anyLong(), anyString(), anyString(), anyInt());
    }

    @Test
    void documentNotFoundReturnsA0420() {
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(null);

        assertThatThrownBy(() -> documentService.update("123", new UpdateDocumentRequest("新名称.docx", null, 0)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0420"));
    }

    @Test
    void updateReturnsKbIdsFromLinks() {
        Document current = doc("旧名称.docx", "L2", 3, OWNER_ID);
        Document saved = doc("新名称.docx", "L2", 4, OWNER_ID);
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(current, saved);
        when(docAccess.canManage(current, user)).thenReturn(true);
        when(documentMapper.updateMetaWithVersion(DOC_ID, TENANT_ID, "新名称.docx", "L2", 3)).thenReturn(1);
        com.yushou.model.dto.DocumentKbRow row = new com.yushou.model.dto.DocumentKbRow();
        row.setDocumentId(DOC_ID);
        row.setKbId(555L);
        when(linkMapper.selectKbIdsForDocuments(TENANT_ID, List.of(DOC_ID))).thenReturn(List.of(row));

        DocumentView view = documentService.update("123", new UpdateDocumentRequest("新名称.docx", null, 3));

        assertThat(view.kbIds()).containsExactly("555");
        assertThat(view.name()).isEqualTo("新名称.docx");
    }
}
