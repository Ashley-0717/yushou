package com.yushou.api.knowledge.service.impl;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.EmbeddingService;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.model.entity.KnowledgeBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B1 Task 3（Review Focus 2 迁移窗口一致性）：检索必须按 kb 活跃索引模型嵌入查询，
 * 而不是全局配置模型——重建完成前 kb 仍是旧模型，绝不出现跨模型余弦。
 */
class KbSearchServiceImplModelTest {

    private KbAccessService access;
    private DocumentChunkMapper chunkMapper;
    private EmbeddingService embeddingService;
    private KbSearchServiceImpl service;
    private KnowledgeBase kb;
    private UserPrincipal user;

    @BeforeEach
    void setUp() {
        access = mock(KbAccessService.class);
        chunkMapper = mock(DocumentChunkMapper.class);
        embeddingService = mock(EmbeddingService.class);
        service = new KbSearchServiceImpl(access, mock(KnowledgeBaseMapper.class),
                chunkMapper, embeddingService, mock(JdbcTemplate.class));
        kb = new KnowledgeBase();
        kb.setId(20L);
        kb.setTenantId(10L);
        kb.setEnabled(true);
        kb.setIndexVersion(0);
        kb.setSensitivityLevel("L2");
        kb.setEmbeddingModel(EmbeddingService.LOCAL_HASH_MODEL);
        user = new UserPrincipal("1", "10", "", "测试", "", null, null, 1);
        when(access.hasPermission(user, KbAccessService.PERM_READ)).thenReturn(true);
        when(access.canRead(kb, user)).thenReturn(true);
        when(chunkMapper.searchVector(anyLong(), anyLong(), anyInt(), anyString(), anyInt()))
                .thenReturn(List.of());
        when(chunkMapper.searchKeyword(anyLong(), anyLong(), anyInt(), anyString(), anyInt()))
                .thenReturn(List.of());
        when(embeddingService.embed(anyString(), anyString())).thenReturn(new float[1024]);
        when(embeddingService.toLiteral(any())).thenReturn("[0]");
    }

    @Test
    void searchEmbedsQueryWithKbModel() {
        service.searchForUser(user, kb, "会议室怎么预约", 5);
        // kb 活跃模型=哈希：即使全局配置了真实模型密钥，查询也必须按哈希嵌入（迁移窗口一致性）
        verify(embeddingService).embed("会议室怎么预约", EmbeddingService.LOCAL_HASH_MODEL);
    }

    @Test
    void searchUsesRealModelWhenKbMigrated() {
        kb.setEmbeddingModel("text-embedding-v4");
        service.searchForUser(user, kb, "会议室怎么预约", 5);
        verify(embeddingService).embed("会议室怎么预约", "text-embedding-v4");
    }
}