package com.yushou.api.knowledge.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.knowledge.service.EmbeddingService;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.model.dto.ChunkInsert;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B1 Task 3：索引按 kb 活跃模型批量嵌入（3 参委托 kb 模型，4 参显式指定）。 */
class KbIndexServiceImplModelTest {

    private DocumentChunkMapper chunkMapper;
    private EmbeddingService embeddingService;
    private KbIndexServiceImpl service;
    private KnowledgeBase kb;
    private Document doc;

    @BeforeEach
    void setUp() {
        chunkMapper = mock(DocumentChunkMapper.class);
        embeddingService = mock(EmbeddingService.class);
        service = new KbIndexServiceImpl(chunkMapper, mock(KnowledgeBaseDocumentMapper.class),
                mock(KnowledgeBaseMapper.class), mock(DocumentMapper.class),
                embeddingService, new ObjectMapper());
        kb = new KnowledgeBase();
        kb.setId(20L);
        kb.setTenantId(10L);
        kb.setSensitivityLevel("L2");
        kb.setEmbeddingModel(EmbeddingService.LOCAL_HASH_MODEL);
        doc = new Document();
        doc.setId(100L);
        doc.setName("会议室预约流程");
        doc.setSensitivityLevel("L2");
        // 无 parseBlocks → 退化为文档名切片，单块
        when(embeddingService.embedBatch(anyList(), any())).thenAnswer(inv -> {
            List<String> texts = inv.getArgument(0);
            return texts.stream().map(t -> new float[1024]).toList();
        });
        when(embeddingService.toLiteral(any())).thenReturn("[0]");
    }

    @Test
    void indexUsesKbModelBatch() {
        int count = service.insertChunks(kb, doc, 1);
        assertThat(count).isEqualTo(1);
        verify(embeddingService).embedBatch(List.of("会议室预约流程"), EmbeddingService.LOCAL_HASH_MODEL);
        ArgumentCaptor<ChunkInsert> captor = ArgumentCaptor.forClass(ChunkInsert.class);
        verify(chunkMapper).insertChunk(captor.capture());
        assertThat(captor.getValue().getEmbedding()).isEqualTo("[0]");
    }

    @Test
    void fourArgOverloadUsesExplicitModel() {
        service.insertChunks(kb, doc, 2, "text-embedding-v4");
        verify(embeddingService).embedBatch(List.of("会议室预约流程"), "text-embedding-v4");
    }
}