package com.yushou.api.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.admin.support.ReauthGuard;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.dto.AddDocumentsRequest;
import com.yushou.api.knowledge.dto.AclInput;
import com.yushou.api.knowledge.dto.CreateKnowledgeBaseRequest;
import com.yushou.api.knowledge.dto.DeleteKnowledgeBaseResponse;
import com.yushou.api.knowledge.dto.ReindexRequest;
import com.yushou.api.knowledge.dto.ReindexResponse;
import com.yushou.api.knowledge.dto.UpdateKnowledgeBaseRequest;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.service.KbIndexService;
import com.yushou.api.knowledge.service.impl.KnowledgeBaseServiceImpl;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AuditLogMapper;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseAclMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.KnowledgeBaseReindexJobMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.model.entity.KnowledgeBaseReindexJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 第 7 章权限复测缺陷回归：
 *  - YS-QA-ISSUE-20261226-01：删除知识库的 X-Reauth-Token 统一走 ReauthGuard（格式非法 → A0402）；
 *  - YS-QA-ISSUE-20261226-02：重建索引仅创建 PENDING 任务并返回，不再同步执行；活跃任务存在时返回 A0430。
 */
class KnowledgeBaseReindexAndDeleteTest {

    private static final long TENANT_ID = 1938471029384760000L;
    private static final long USER_ID = 1938471029384761002L;
    private static final long KB_ID = 395061770055716864L;

    private KbAccessService access;
    private KnowledgeBaseMapper kbMapper;
    private KnowledgeBaseAclMapper aclMapper;
    private KnowledgeBaseDocumentMapper linkMapper;
    private DocumentMapper documentMapper;
    private DocumentChunkMapper chunkMapper;
    private KnowledgeBaseReindexJobMapper reindexJobMapper;
    private TaskMapper taskRecordMapper;
    private AuditLogMapper auditRecordMapper;
    private KbIndexService indexService;
    private ReauthGuard reauthGuard;
    private DocAccessService docAccess;
    private com.yushou.api.knowledge.service.EmbeddingService embeddingService;
    private KnowledgeBaseServiceImpl service;
    private UserPrincipal user;
    private KnowledgeBase kb;

    @BeforeEach
    void setUp() {
        access = mock(KbAccessService.class);
        kbMapper = mock(KnowledgeBaseMapper.class);
        aclMapper = mock(KnowledgeBaseAclMapper.class);
        linkMapper = mock(KnowledgeBaseDocumentMapper.class);
        documentMapper = mock(DocumentMapper.class);
        chunkMapper = mock(DocumentChunkMapper.class);
        reindexJobMapper = mock(KnowledgeBaseReindexJobMapper.class);
        taskRecordMapper = mock(TaskMapper.class);
        auditRecordMapper = mock(AuditLogMapper.class);
        indexService = mock(KbIndexService.class);
        reauthGuard = mock(ReauthGuard.class);
        docAccess = mock(DocAccessService.class);
        embeddingService = mock(com.yushou.api.knowledge.service.EmbeddingService.class);
        when(embeddingService.activeModelId()).thenReturn("local-hash-1.0");

        service = new KnowledgeBaseServiceImpl(access, kbMapper, aclMapper, linkMapper, documentMapper,
                chunkMapper, reindexJobMapper, taskRecordMapper, auditRecordMapper, indexService,
                reauthGuard, new ObjectMapper(), docAccess, embeddingService);

        user = new UserPrincipal(String.valueOf(USER_ID), String.valueOf(TENANT_ID), "",
                "李艳雪", "", null, null, 1);
        kb = new KnowledgeBase();
        kb.setId(KB_ID);
        kb.setTenantId(TENANT_ID);
        kb.setIndexVersion(0);

        when(access.requireUser()).thenReturn(user);
        when(access.requireKb(TENANT_ID, KB_ID)).thenReturn(kb);
    }

    // ------------------------------------------------------------------ P0-1：7.7 加文档校验读权限

    @Test
    void addDocumentsRejectsDocumentOutsideCallerReadableScope() {
        Document doc = new Document();
        doc.setId(8001L);
        doc.setTenantId(TENANT_ID);
        doc.setOwnerId(9999L);
        when(documentMapper.selectActiveByIds(TENANT_ID, List.of(8001L))).thenReturn(List.of(doc));
        doThrow(new BizException(ErrorCode.DATA_FORBIDDEN, "document is not accessible to current user"))
                .when(docAccess).requireReadable(eq(doc), eq(user));

        assertThatThrownBy(() -> service.addDocuments(String.valueOf(KB_ID),
                new AddDocumentsRequest(List.of("8001"))))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0302");
        verify(docAccess).requireReadable(doc, user);
        verify(linkMapper, never()).insertLink(anyLong(), anyLong(), anyLong(), anyLong());
    }

    // ------------------------------------------------------------------ P1-3：密级变更同步切片

    @Test
    void updateSensitivitySyncsExistingChunkSensitivity() {
        kb.setSensitivityLevel("L2");
        kb.setVersion(0);
        when(kbMapper.updateWithVersion(any(KnowledgeBase.class), eq(0))).thenReturn(1);
        when(kbMapper.selectActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(aclMapper.selectByKb(TENANT_ID, KB_ID)).thenReturn(List.of());

        service.update(String.valueOf(KB_ID), new UpdateKnowledgeBaseRequest(null, null, null, "L3", null, null, 0));

        verify(chunkMapper).updateSensitivityByKb(TENANT_ID, KB_ID, "L3");
    }

    @Test
    void updateWithoutSensitivityChangeDoesNotTouchChunks() {
        kb.setSensitivityLevel("L2");
        kb.setVersion(0);
        when(kbMapper.updateWithVersion(any(KnowledgeBase.class), eq(0))).thenReturn(1);
        when(kbMapper.selectActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(aclMapper.selectByKb(TENANT_ID, KB_ID)).thenReturn(List.of());

        service.update(String.valueOf(KB_ID), new UpdateKnowledgeBaseRequest("new name", null, null, null, null, null, 0));

        verify(chunkMapper, never()).updateSensitivityByKb(anyLong(), anyLong(), anyString());
    }

    // ------------------------------------------------------------------ 缺陷二：7.9 重建索引

    @Test
    void reindexCreatesPendingJobOnlyAndDoesNotRebuildSynchronously() {
        when(kbMapper.lockActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(reindexJobMapper.countActive(TENANT_ID, KB_ID)).thenReturn(0L);
        when(linkMapper.countActiveDocuments(TENANT_ID, KB_ID)).thenReturn(2L);

        ReindexResponse resp = service.reindex(String.valueOf(KB_ID), new ReindexRequest("回归测试重建"));

        assertThat(resp.status()).isEqualTo("PENDING");
        assertThat(resp.kbId()).isEqualTo(String.valueOf(KB_ID));
        assertThat(resp.reindexJobId()).isNotBlank();

        ArgumentCaptor<KnowledgeBaseReindexJob> captor = ArgumentCaptor.forClass(KnowledgeBaseReindexJob.class);
        verify(reindexJobMapper).insert(captor.capture());
        KnowledgeBaseReindexJob job = captor.getValue();
        assertThat(job.getStatus()).isEqualTo("PENDING");
        assertThat(job.getFromIndexVersion()).isEqualTo(0);
        assertThat(job.getToIndexVersion()).isEqualTo(1);
        assertThat(job.getTotalDocs()).isEqualTo(2);
        assertThat(job.getStartedAt()).isNull();
        verify(kbMapper).updateIndexStatus(KB_ID, TENANT_ID, "REBUILDING");
        // 请求线程不再同步执行重建（切片写入、版本切换、任务终态都由异步 worker 负责）
        verifyNoInteractions(indexService);
        verify(kbMapper, never()).updateIndexState(anyLong(), anyLong(), anyString(), eq(1), any(), anyString());
    }

    @Test
    void reindexRejectedWithA0430WhenActiveJobExists() {
        when(kbMapper.lockActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(reindexJobMapper.countActive(TENANT_ID, KB_ID)).thenReturn(1L);

        assertThatThrownBy(() -> service.reindex(String.valueOf(KB_ID), new ReindexRequest("重复触发")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0430"));
        verify(reindexJobMapper, never()).insert(any(KnowledgeBaseReindexJob.class));
        verify(kbMapper, never()).updateIndexStatus(anyLong(), anyLong(), anyString());
        verifyNoInteractions(indexService);
    }

    // ------------------------------------------------------------------ 缺陷一：7.5 删除知识库

    @Test
    void deleteRejectsMalformedReauthTokenAsA0402() {
        doThrow(BizException.of(ErrorCode.PARAM_INVALID, "invalid X-Reauth-Token format"))
                .when(reauthGuard).require("short");

        assertThatThrownBy(() -> service.delete(String.valueOf(KB_ID), "short"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0402"));
        verify(reauthGuard).require("short");
        verify(kbMapper, never()).softDelete(anyLong(), anyLong());
    }

    @Test
    void deleteConsumesTokenThroughReauthGuard() {
        when(linkMapper.selectDocumentIds(TENANT_ID, KB_ID)).thenReturn(List.of());
        when(kbMapper.softDelete(KB_ID, TENANT_ID)).thenReturn(1);

        DeleteKnowledgeBaseResponse resp = service.delete(String.valueOf(KB_ID), "ra_valid-token");

        assertThat(resp.deleted()).isTrue();
        assertThat(resp.kbId()).isEqualTo(String.valueOf(KB_ID));
        verify(reauthGuard).require("ra_valid-token");
        verify(kbMapper).softDelete(KB_ID, TENANT_ID);
    }

    // ------------------------------------------------------------------ B1 Task 3：模型标识真值与迁移

    @Test
    void createDefaultsToActiveModelWithKey() {
        when(embeddingService.activeModelId()).thenReturn("text-embedding-v4");
        java.util.concurrent.atomic.AtomicReference<KnowledgeBase> inserted = new java.util.concurrent.atomic.AtomicReference<>();
        org.mockito.Mockito.doAnswer(inv -> {
            inserted.set(inv.getArgument(0));
            return 1;
        }).when(kbMapper).insert(any(KnowledgeBase.class));
        when(kbMapper.selectActive(anyLong(), eq(TENANT_ID))).thenAnswer(inv -> inserted.get());
        when(aclMapper.selectByKb(eq(TENANT_ID), anyLong())).thenReturn(List.of());

        service.create(new CreateKnowledgeBaseRequest("新库", null,
                new AclInput("ALL", null, null, null), "L2", null, null));

        assertThat(inserted.get().getEmbeddingModel()).isEqualTo("text-embedding-v4");
    }

    @Test
    void createDefaultsToHashWithoutKey() {
        // setUp 默认 activeModelId=local-hash-1.0（无密钥）
        java.util.concurrent.atomic.AtomicReference<KnowledgeBase> inserted = new java.util.concurrent.atomic.AtomicReference<>();
        org.mockito.Mockito.doAnswer(inv -> {
            inserted.set(inv.getArgument(0));
            return 1;
        }).when(kbMapper).insert(any(KnowledgeBase.class));
        when(kbMapper.selectActive(anyLong(), eq(TENANT_ID))).thenAnswer(inv -> inserted.get());
        when(aclMapper.selectByKb(eq(TENANT_ID), anyLong())).thenReturn(List.of());

        service.create(new CreateKnowledgeBaseRequest("新库", null,
                new AclInput("ALL", null, null, null), "L2", null, null));

        assertThat(inserted.get().getEmbeddingModel()).isEqualTo("local-hash-1.0");
    }

    @Test
    void updateModelChangeEnqueuesReindex() {
        kb.setEmbeddingModel("local-hash-1.0");
        kb.setVersion(0);
        when(kbMapper.updateWithVersion(any(KnowledgeBase.class), eq(0))).thenReturn(1);
        when(kbMapper.selectActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(aclMapper.selectByKb(TENANT_ID, KB_ID)).thenReturn(List.of());
        when(kbMapper.lockActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(reindexJobMapper.countActive(TENANT_ID, KB_ID)).thenReturn(0L);
        when(linkMapper.countActiveDocuments(TENANT_ID, KB_ID)).thenReturn(0L);

        service.update(String.valueOf(KB_ID),
                new UpdateKnowledgeBaseRequest(null, null, null, null, "text-embedding-v4", null, 0));

        // 模型标识不直接写：仍为旧模型，迁移经重建任务原子切换
        assertThat(kb.getEmbeddingModel()).isEqualTo("local-hash-1.0");
        ArgumentCaptor<KnowledgeBaseReindexJob> captor = ArgumentCaptor.forClass(KnowledgeBaseReindexJob.class);
        verify(reindexJobMapper).insert(captor.capture());
        assertThat(captor.getValue().getTargetEmbeddingModel()).isEqualTo("text-embedding-v4");
        verify(kbMapper).updateIndexStatus(KB_ID, TENANT_ID, "REBUILDING");
    }

    @Test
    void updateModelChangeRejectedWhenActiveJobExists() {
        kb.setEmbeddingModel("local-hash-1.0");
        kb.setVersion(0);
        when(kbMapper.updateWithVersion(any(KnowledgeBase.class), eq(0))).thenReturn(1);
        when(kbMapper.lockActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(reindexJobMapper.countActive(TENANT_ID, KB_ID)).thenReturn(1L);

        assertThatThrownBy(() -> service.update(String.valueOf(KB_ID),
                new UpdateKnowledgeBaseRequest(null, null, null, null, "text-embedding-v4", null, 0)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0430"));
        verify(reindexJobMapper, never()).insert(any(KnowledgeBaseReindexJob.class));
    }

    @Test
    void reindexTargetDefaultsToActiveModelWithKey() {
        kb.setEmbeddingModel("local-hash-1.0");
        when(embeddingService.activeModelId()).thenReturn("text-embedding-v4");
        when(kbMapper.lockActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(reindexJobMapper.countActive(TENANT_ID, KB_ID)).thenReturn(0L);
        when(linkMapper.countActiveDocuments(TENANT_ID, KB_ID)).thenReturn(0L);

        service.reindex(String.valueOf(KB_ID), new ReindexRequest("迁移到真实模型"));

        ArgumentCaptor<KnowledgeBaseReindexJob> captor = ArgumentCaptor.forClass(KnowledgeBaseReindexJob.class);
        verify(reindexJobMapper).insert(captor.capture());
        assertThat(captor.getValue().getTargetEmbeddingModel()).isEqualTo("text-embedding-v4");
    }

    @Test
    void reindexTargetDefaultsToKbModelWithoutKey() {
        kb.setEmbeddingModel("local-hash-1.0");
        // setUp 默认 activeModelId=local-hash-1.0（无密钥）→ 保持 kb 现模型
        when(kbMapper.lockActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(reindexJobMapper.countActive(TENANT_ID, KB_ID)).thenReturn(0L);
        when(linkMapper.countActiveDocuments(TENANT_ID, KB_ID)).thenReturn(0L);

        service.reindex(String.valueOf(KB_ID), new ReindexRequest("常规重建"));

        ArgumentCaptor<KnowledgeBaseReindexJob> captor = ArgumentCaptor.forClass(KnowledgeBaseReindexJob.class);
        verify(reindexJobMapper).insert(captor.capture());
        assertThat(captor.getValue().getTargetEmbeddingModel()).isEqualTo("local-hash-1.0");
    }

    @Test
    void reindexExplicitInvalidModelRejected() {
        when(kbMapper.lockActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(reindexJobMapper.countActive(TENANT_ID, KB_ID)).thenReturn(0L);

        assertThatThrownBy(() -> service.reindex(String.valueOf(KB_ID),
                new ReindexRequest("非法模型", "bogus-model")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0402"));
        verify(reindexJobMapper, never()).insert(any(KnowledgeBaseReindexJob.class));
    }
}
