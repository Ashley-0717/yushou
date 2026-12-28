package com.yushou.api.knowledge;

import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.api.framework.web.TraceIdFilter;
import com.yushou.api.knowledge.controller.KnowledgeBaseController;
import com.yushou.api.knowledge.dto.AclOptionsResponse;
import com.yushou.api.knowledge.service.KbSearchService;
import com.yushou.api.knowledge.service.KnowledgeBaseAclOptionService;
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
    private KnowledgeBaseAclOptionService aclOptionService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        kbService = mock(KnowledgeBaseService.class);
        KbSearchService searchService = mock(KbSearchService.class);
        aclOptionService = mock(KnowledgeBaseAclOptionService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new KnowledgeBaseController(kbService, searchService, aclOptionService))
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
    void aclOptionsReturnsTenantDepartmentsRolesAndMembers() throws Exception {
        when(aclOptionService.aclOptions()).thenReturn(new AclOptionsResponse(
                List.of(new AclOptionsResponse.DepartmentOption("1001", "研发部")),
                List.of(new AclOptionsResponse.RoleOption("EMPLOYEE", "员工")),
                List.of(new AclOptionsResponse.MemberOption("3001", "张三"))));

        mockMvc.perform(get("/api/knowledge_bases/acl_options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.departments[0].deptId").value("1001"))
                .andExpect(jsonPath("$.data.departments[0].name").value("研发部"))
                .andExpect(jsonPath("$.data.roles[0].code").value("EMPLOYEE"))
                .andExpect(jsonPath("$.data.roles[0].name").value("员工"))
                .andExpect(jsonPath("$.data.members[0].userId").value("3001"))
                .andExpect(jsonPath("$.data.members[0].name").value("张三"));
    }

    @Test
    void aclOptionsIsReadOnlyAndDoesNotRequireIdempotency() throws Exception {
        Method aclOptions = KnowledgeBaseController.class.getMethod("aclOptions");
        assertThat(aclOptions.isAnnotationPresent(Idempotent.class)).isFalse();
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
