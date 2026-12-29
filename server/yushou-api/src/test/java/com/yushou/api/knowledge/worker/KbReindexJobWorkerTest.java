package com.yushou.api.knowledge.worker;

import com.yushou.api.knowledge.service.KbIndexService;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.model.entity.KnowledgeBaseReindexJob;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.KnowledgeBaseReindexJobMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 7.9 重建索引异步 worker：认领、版本切换、失败回滚与状态回落。 */
class KbReindexJobWorkerTest {

    private static final long TENANT_ID = 10L;
    private static final long KB_ID = 20L;
    private static final long JOB_ID = 900L;
    private static final long DOC_ID = 100L;

    private KnowledgeBaseReindexJobMapper reindexJobMapper;
    private KnowledgeBaseMapper kbMapper;
    private KnowledgeBaseDocumentMapper linkMapper;
    private DocumentMapper documentMapper;
    private DocumentChunkMapper chunkMapper;
    private KbIndexService indexService;
    private KbReindexJobWorker worker;

    private KnowledgeBaseReindexJob job;
    private KnowledgeBase kb;
    private Document doc;

    @BeforeEach
    void setUp() {
        reindexJobMapper = mock(KnowledgeBaseReindexJobMapper.class);
        kbMapper = mock(KnowledgeBaseMapper.class);
        linkMapper = mock(KnowledgeBaseDocumentMapper.class);
        documentMapper = mock(DocumentMapper.class);
        chunkMapper = mock(DocumentChunkMapper.class);
        indexService = mock(KbIndexService.class);

        worker = new KbReindexJobWorker(reindexJobMapper, kbMapper, linkMapper, documentMapper,
                chunkMapper, indexService, Runnable::run, TransactionOperations.withoutTransaction());

        job = new KnowledgeBaseReindexJob();
        job.setId(JOB_ID);
        job.setTenantId(TENANT_ID);
        job.setKbId(KB_ID);
        job.setStatus("PENDING");
        job.setFromIndexVersion(0);
        job.setToIndexVersion(1);

        kb = new KnowledgeBase();
        kb.setId(KB_ID);
        kb.setTenantId(TENANT_ID);
        kb.setIndexVersion(0);
        kb.setEmbeddingModel("local-hash-1.0");

        doc = new Document();
        doc.setId(DOC_ID);
    }

    @Test
    void claimsAndRebuildsIntoNewVersionThenSwitchesAtomically() {
        when(reindexJobMapper.claim(eq(JOB_ID), any())).thenReturn(1);
        when(kbMapper.selectActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(linkMapper.selectDocumentIds(TENANT_ID, KB_ID)).thenReturn(List.of(DOC_ID));
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(doc);
        when(linkMapper.countActiveDocuments(TENANT_ID, KB_ID)).thenReturn(1L);
        when(chunkMapper.countByKb(TENANT_ID, KB_ID, 1)).thenReturn(3L);

        worker.runOne(job);

        verify(chunkMapper).deleteByKbVersion(TENANT_ID, KB_ID, 1);
        verify(indexService).insertChunks(kb, doc, 1, "local-hash-1.0");
        verify(chunkMapper).deleteByKbExceptVersion(TENANT_ID, KB_ID, 1);
        verify(linkMapper).refreshIndexedCounts(TENANT_ID, KB_ID, 1);
        verify(kbMapper).updateCounters(KB_ID, TENANT_ID, 1, 3);
        verify(kbMapper).updateEmbeddingModel(KB_ID, TENANT_ID, "local-hash-1.0");
        verify(kbMapper).updateIndexState(eq(KB_ID), eq(TENANT_ID), eq("READY"), eq(1), any(), eq(""));
        verify(reindexJobMapper).finish(eq(JOB_ID), eq("SUCCEEDED"), eq(1), eq(""), any());
    }

    @Test
    void failedRebuildMarksJobFailedAndRestoresOldVersion() {
        when(reindexJobMapper.claim(eq(JOB_ID), any())).thenReturn(1);
        when(kbMapper.selectActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(linkMapper.selectDocumentIds(TENANT_ID, KB_ID)).thenReturn(List.of(DOC_ID));
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(doc);
        doThrow(new RuntimeException("embedding failed"))
                .when(indexService).insertChunks(kb, doc, 1, "local-hash-1.0");

        worker.runOne(job);

        verify(reindexJobMapper).finish(eq(JOB_ID), eq("FAILED"), eq(0), eq("embedding failed"), any());
        // 旧索引版本保持 0，indexStatus 回落 READY，并记录失败原因
        verify(kbMapper).updateIndexState(eq(KB_ID), eq(TENANT_ID), eq("READY"), eq(0),
                isNull(), eq("embedding failed"));
        verify(kbMapper, never()).updateCounters(eq(KB_ID), eq(TENANT_ID), eq(0), eq(0));
        verify(kbMapper, never()).updateEmbeddingModel(anyLong(), anyLong(), anyString());
    }

    @Test
    void workerSuccessSwitchesModel() {
        job.setTargetEmbeddingModel("text-embedding-v4");
        when(reindexJobMapper.claim(eq(JOB_ID), any())).thenReturn(1);
        when(kbMapper.selectActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(linkMapper.selectDocumentIds(TENANT_ID, KB_ID)).thenReturn(List.of(DOC_ID));
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(doc);
        when(linkMapper.countActiveDocuments(TENANT_ID, KB_ID)).thenReturn(1L);
        when(chunkMapper.countByKb(TENANT_ID, KB_ID, 1)).thenReturn(3L);

        worker.runOne(job);

        // 目标模型写新版本切片，成功事务内模型标识与 index_version 一起原子切换
        verify(indexService).insertChunks(kb, doc, 1, "text-embedding-v4");
        verify(kbMapper).updateEmbeddingModel(KB_ID, TENANT_ID, "text-embedding-v4");
        verify(kbMapper).updateIndexState(eq(KB_ID), eq(TENANT_ID), eq("READY"), eq(1), any(), eq(""));
        verify(reindexJobMapper).finish(eq(JOB_ID), eq("SUCCEEDED"), eq(1), eq(""), any());
    }

    @Test
    void workerFailureKeepsOldModel() {
        job.setTargetEmbeddingModel("text-embedding-v4");
        when(reindexJobMapper.claim(eq(JOB_ID), any())).thenReturn(1);
        when(kbMapper.selectActive(KB_ID, TENANT_ID)).thenReturn(kb);
        when(linkMapper.selectDocumentIds(TENANT_ID, KB_ID)).thenReturn(List.of(DOC_ID));
        when(documentMapper.selectActive(DOC_ID, TENANT_ID)).thenReturn(doc);
        doThrow(new RuntimeException("embedding failed"))
                .when(indexService).insertChunks(kb, doc, 1, "text-embedding-v4");

        worker.runOne(job);

        // 失败不触碰模型标识：旧索引（哈希）继续服务，可重试
        verify(kbMapper, never()).updateEmbeddingModel(anyLong(), anyLong(), anyString());
        verify(kbMapper).updateIndexState(eq(KB_ID), eq(TENANT_ID), eq("READY"), eq(0),
                isNull(), eq("embedding failed"));
        verify(reindexJobMapper).finish(eq(JOB_ID), eq("FAILED"), eq(0), eq("embedding failed"), any());
    }

    @Test
    void skipsJobAlreadyClaimedByAnotherWorker() {
        when(reindexJobMapper.claim(eq(JOB_ID), any())).thenReturn(0);

        worker.runOne(job);

        verifyNoInteractions(kbMapper, linkMapper, documentMapper, chunkMapper, indexService);
        verify(reindexJobMapper, never()).finish(any(Long.class), any(), any(Integer.class), any(), any());
    }

    @Test
    void missingKnowledgeBaseMarksJobFailed() {
        when(reindexJobMapper.claim(eq(JOB_ID), any())).thenReturn(1);
        when(kbMapper.selectActive(KB_ID, TENANT_ID)).thenReturn(null);

        worker.runOne(job);

        verify(reindexJobMapper).finish(eq(JOB_ID), eq("FAILED"), eq(0),
                contains("knowledge base not found"), any());
        verify(kbMapper).updateIndexState(eq(KB_ID), eq(TENANT_ID), eq("READY"), eq(0),
                isNull(), contains("knowledge base not found"));
    }
}
