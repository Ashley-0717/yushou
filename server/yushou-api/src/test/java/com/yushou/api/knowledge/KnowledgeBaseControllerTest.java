package com.yushou.api.knowledge;

import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.api.framework.web.TraceIdFilter;
import com.yushou.api.knowledge.controller.KnowledgeBaseController;
import com.yushou.api.knowledge.service.KbSearchService;
import com.yushou.api.knowledge.service.KnowledgeBaseService;
import com.yushou.common.api.PageResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class KnowledgeBaseControllerTest {

    private KnowledgeBaseService kbService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        kbService = mock(KnowledgeBaseService.class);
        KbSearchService searchService = mock(KbSearchService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new KnowledgeBaseController(kbService, searchService))
                .addFilters(new TraceIdFilter())
                .build();
    }

    @Test
    void listReturnsUnifiedPageResult() throws Exception {
        when(kbService.list(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(PageResult.of(List.of(), 0, 1, 20));

        mockMvc.perform(get("/api/knowledge_bases").param("pageNum", "1").param("pageSize", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.pageNum").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.pages").value(0))
                .andExpect(jsonPath("$.data.list").isArray());
    }

    @Test
    void writeEndpointsRequireIdempotencyButSearchDoesNot() throws Exception {
        Method create = KnowledgeBaseController.class.getMethod("create", com.yushou.api.knowledge.dto.CreateKnowledgeBaseRequest.class);
        Method update = KnowledgeBaseController.class.getMethod("update", String.class, com.yushou.api.knowledge.dto.UpdateKnowledgeBaseRequest.class);
        Method delete = KnowledgeBaseController.class.getMethod("delete", String.class, String.class);
        Method search = KnowledgeBaseController.class.getMethod("search", String.class, com.yushou.api.knowledge.dto.SearchRequest.class);

        assertThat(create.isAnnotationPresent(Idempotent.class)).isTrue();
        assertThat(update.isAnnotationPresent(Idempotent.class)).isTrue();
        assertThat(delete.isAnnotationPresent(Idempotent.class)).isTrue();
        // 7.10 检索测试为只读 POST，不需要 Idempotency-Key
        assertThat(search.isAnnotationPresent(Idempotent.class)).isFalse();
    }
}
