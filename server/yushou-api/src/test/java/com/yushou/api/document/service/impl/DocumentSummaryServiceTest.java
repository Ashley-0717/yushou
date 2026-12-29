package com.yushou.api.document.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.document.dto.DocumentSummaryDetailView;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.document.service.DocumentParseService;
import com.yushou.api.document.support.DocAuditSupport;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.FileStorageService;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.common.api.PageResult;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.DocumentSummaryMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.DocumentSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 8.6 最新摘要回显：基础字段、引用解析与 L3 脱敏。
 */
class DocumentSummaryServiceTest {

    private static final String TENANT = "100";
    private static final String USER = "200";

    private DocAccessService docAccess;
    private DocumentMapper documentMapper;
    private DocumentSummaryMapper documentSummaryMapper;
    private ConfirmationMapper confirmationMapper;
    private DocumentServiceImpl documentService;
    private UserPrincipal user;

    @BeforeEach
    void setUp() {
        docAccess = mock(DocAccessService.class);
        documentMapper = mock(DocumentMapper.class);
        documentSummaryMapper = mock(DocumentSummaryMapper.class);
        confirmationMapper = mock(ConfirmationMapper.class);
        documentService = new DocumentServiceImpl(docAccess, mock(KbAccessService.class), documentMapper,
                mock(com.yushou.mapper.DocumentChunkMapper.class), documentSummaryMapper, mock(KnowledgeBaseDocumentMapper.class), mock(FileObjectMapper.class),
                mock(FileStorageService.class), new StorageProperties(), mock(TaskExecutionService.class),
                mock(DocumentParseService.class), confirmationMapper, mock(DocAuditSupport.class),
                new ObjectMapper(), mock(ThreadPoolTaskExecutor.class));
        user = new UserPrincipal(USER, TENANT, "300", "林晓彤", "a@example.com",
                Set.of("EMPLOYEE"), Set.of("document:read"), 1);
        when(docAccess.requireUser()).thenReturn(user);
        when(docAccess.parseId("123", "documentId")).thenReturn(123L);
    }

    private Document doc() {
        Document doc = new Document();
        doc.setId(123L);
        doc.setTenantId(100L);
        doc.setOwnerId(999L);
        doc.setSensitivityLevel("L3");
        doc.setParseStatus("PARSED");
        return doc;
    }

    @Test
    void latestSummaryReturnsEmptyShapeWhenNoRecord() {
        when(documentMapper.selectActive(123L, 100L)).thenReturn(doc());

        DocumentSummaryDetailView view = documentService.latestSummary("123");

        assertThat(view.hasSummary()).isFalse();
        assertThat(view.summary()).isEmpty();
        assertThat(view.citations()).isEmpty();
        assertThat(view.documentId()).isEqualTo("123");
    }

    @Test
    void latestSummaryReturnsPersistedContentAndMasksForSharedL3Viewer() {
        when(documentMapper.selectActive(123L, 100L)).thenReturn(doc());
        when(docAccess.requiresSensitivityMask(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(user)))
                .thenReturn(true);
        DocumentSummary row = new DocumentSummary();
        row.setId(1L);
        row.setTenantId(100L);
        row.setDocumentId(123L);
        row.setSummary("联系人手机号 13812345678，邮箱 alice@example.com");
        row.setCitations("[{\"index\":1,\"pageNo\":2,\"sectionPath\":\"联系人 13812345678\","
                + "\"quote\":\"邮箱 alice@example.com\"}]");
        row.setFocus("联系人");
        row.setTaskId(9001L);
        row.setCreatedAt(OffsetDateTime.of(2026, 12, 29, 1, 0, 0, 0, ZoneOffset.UTC));
        row.setUpdatedAt(OffsetDateTime.of(2026, 12, 29, 1, 0, 0, 0, ZoneOffset.UTC));
        when(documentSummaryMapper.selectByDocument(100L, 123L)).thenReturn(row);

        DocumentSummaryDetailView view = documentService.latestSummary("123");

        assertThat(view.hasSummary()).isTrue();
        assertThat(view.taskId()).isEqualTo("9001");
        assertThat(view.focus()).isEqualTo("联系人");
        assertThat(view.summary()).contains("138****5678").contains("a***@example.com")
                .doesNotContain("13812345678").doesNotContain("alice@example.com");
        assertThat(view.citations()).hasSize(1);
        assertThat(String.valueOf(view.citations().get(0).get("quote"))).contains("a***@example.com")
                .doesNotContain("alice@example.com");
        assertThat(String.valueOf(view.citations().get(0).get("sectionPath"))).contains("138****5678");
    }

    @Test
    void latestSummaryEchoesActiveGeneratingTask() {
        when(documentMapper.selectActive(123L, 100L)).thenReturn(doc());
        DocumentSummary row = new DocumentSummary();
        row.setId(2L);
        row.setTenantId(100L);
        row.setDocumentId(123L);
        row.setSummary("");
        row.setGeneratingTaskId(9002L);
        row.setGeneratingStartedAt(OffsetDateTime.now(ZoneOffset.UTC));
        when(documentSummaryMapper.selectByDocument(100L, 123L)).thenReturn(row);

        DocumentSummaryDetailView view = documentService.latestSummary("123");

        assertThat(view.hasSummary()).isFalse();
        assertThat(view.generating()).isTrue();
        assertThat(view.generatingTaskId()).isEqualTo("9002");
    }

    @Test
    void latestSummaryIgnoresStaleGeneratingTask() {
        when(documentMapper.selectActive(123L, 100L)).thenReturn(doc());
        DocumentSummary row = new DocumentSummary();
        row.setId(2L);
        row.setTenantId(100L);
        row.setDocumentId(123L);
        row.setSummary("");
        row.setGeneratingTaskId(9002L);
        row.setGeneratingStartedAt(OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(30));
        when(documentSummaryMapper.selectByDocument(100L, 123L)).thenReturn(row);

        DocumentSummaryDetailView view = documentService.latestSummary("123");

        assertThat(view.hasSummary()).isFalse();
        assertThat(view.generating()).isFalse();
        assertThat(view.generatingTaskId()).isEmpty();
    }

    @Test
    void listMarksSummaryGeneratingAndPendingDelete() {
        Document doc = doc();
        doc.setName("合同.docx");
        doc.setFileId(55L);
        doc.setFileType("DOCX");
        doc.setOwnerId(200L);
        doc.setOwnerName("林晓彤");
        when(docAccess.isTenantAdmin(user)).thenReturn(true);
        when(documentMapper.countDocumentList(100L, null, null, null, null, null, null)).thenReturn(1L);
        when(documentMapper.selectDocumentList(org.mockito.ArgumentMatchers.eq(100L),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq("createdAt"), org.mockito.ArgumentMatchers.eq("DESC"),
                org.mockito.ArgumentMatchers.eq(20), org.mockito.ArgumentMatchers.eq(0L)))
                .thenReturn(List.of(doc));
        DocumentSummary state = new DocumentSummary();
        state.setDocumentId(123L);
        state.setSummary("");
        state.setGeneratingTaskId(9002L);
        state.setGeneratingStartedAt(OffsetDateTime.now(ZoneOffset.UTC));
        when(documentSummaryMapper.selectStatesByDocumentIds(100L, List.of(123L))).thenReturn(List.of(state));
        ConfirmationMapper.PendingDocumentDelete pending = new ConfirmationMapper.PendingDocumentDelete();
        pending.setId(88L);
        pending.setPayload("{\"documentIds\":[\"123\",\"456\"]}");
        when(confirmationMapper.selectPendingDocumentDeletes(100L, 200L)).thenReturn(List.of(pending));

        PageResult<com.yushou.api.document.dto.DocumentSummaryView> page =
                documentService.list(null, null, null, null, null, 1, 20, null, null);

        assertThat(page.getList()).hasSize(1);
        var row = page.getList().get(0);
        assertThat(row.hasSummary()).isFalse();
        assertThat(row.summaryGenerating()).isTrue();
        assertThat(row.deletePending()).isTrue();
    }
}
