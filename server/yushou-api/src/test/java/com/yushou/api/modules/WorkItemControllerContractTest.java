package com.yushou.api.modules;

import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.common.vo.TaskAcceptedVO;
import com.yushou.api.modules.support.ContractTestSupport;
import com.yushou.api.modules.workitem.controller.WorkItemController;
import com.yushou.api.modules.workitem.dto.AddCommentRequest;
import com.yushou.api.modules.workitem.dto.CreateWorkItemRequest;
import com.yushou.api.modules.workitem.dto.UpdateWorkItemRequest;
import com.yushou.api.modules.workitem.dto.WorkItemListQuery;
import com.yushou.api.modules.workitem.service.WorkItemService;
import com.yushou.api.modules.workitem.vo.WorkItemBoardVO;
import com.yushou.api.modules.workitem.vo.WorkItemCommentCreatedVO;
import com.yushou.api.modules.workitem.vo.WorkItemDeleteVO;
import com.yushou.api.modules.workitem.vo.WorkItemVO;
import com.yushou.common.api.PageResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 任务协同模块（12.1~12.11）契约测试：参数校验错误码、分页/排序白名单、202 语义、presence 标记绑定、
 * 路由优先级（board 与 {workItemId}）与统一信封；Service 用 Mockito 桩替换（真实业务逻辑见
 * WorkItemServiceImplTest），验证合法请求能通过绑定与校验到达业务层。
 */
class WorkItemControllerContractTest {

    private WorkItemService workItemService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        workItemService = mock(WorkItemService.class);
        when(workItemService.create(any(CreateWorkItemRequest.class))).thenAnswer(invocation -> workItemVO("w-1"));
        when(workItemService.list(any(WorkItemListQuery.class))).thenAnswer(invocation -> {
            WorkItemListQuery query = invocation.getArgument(0);
            return PageResult.of(List.of(), 0, query);
        });
        when(workItemService.board(any())).thenAnswer(invocation -> new WorkItemBoardVO());
        when(workItemService.extract(any())).thenAnswer(invocation -> {
            TaskAcceptedVO vo = new TaskAcceptedVO();
            vo.setTaskId("1938471029384760001");
            vo.setStatus("CREATED");
            return vo;
        });
        when(workItemService.detail(anyString())).thenAnswer(invocation -> workItemVO(invocation.getArgument(0)));
        when(workItemService.update(anyString(), any(UpdateWorkItemRequest.class)))
                .thenAnswer(invocation -> workItemVO(invocation.getArgument(0)));
        when(workItemService.updateStatus(anyString(), any())).thenAnswer(invocation -> workItemVO(invocation.getArgument(0)));
        when(workItemService.delete(anyString())).thenAnswer(invocation -> {
            WorkItemDeleteVO vo = new WorkItemDeleteVO();
            vo.setWorkItemId(invocation.getArgument(0));
            vo.setDeleted(true);
            vo.setExternalTaskRemained(false);
            return vo;
        });
        when(workItemService.comments(anyString(), any())).thenAnswer(invocation -> {
            Object pageQuery = invocation.getArgument(1);
            return PageResult.of(List.of(), 0, (com.yushou.common.api.PageQuery) pageQuery);
        });
        when(workItemService.addComment(anyString(), any(AddCommentRequest.class))).thenAnswer(invocation -> {
            WorkItemCommentCreatedVO vo = new WorkItemCommentCreatedVO();
            vo.setCommentId("c-1");
            vo.setWorkItemId(invocation.getArgument(0));
            vo.setContent("收到");
            vo.setAuthorId("1938471029384751001");
            vo.setAuthorName("张三");
            vo.setCreatedAt("2026-12-25 06:00:00");
            return vo;
        });
        when(workItemService.sync(any())).thenAnswer(invocation -> confirmationRef());
        mockMvc = ContractTestSupport.mockMvc(new WorkItemController(workItemService));
    }

    private static WorkItemVO workItemVO(String id) {
        WorkItemVO vo = new WorkItemVO();
        vo.setWorkItemId(id);
        vo.setTitle("整理周报");
        vo.setStatus("TODO");
        vo.setPriority("MEDIUM");
        vo.setVersion(0);
        return vo;
    }

    private static ConfirmationRefVO confirmationRef() {
        ConfirmationRefVO vo = new ConfirmationRefVO();
        vo.setConfirmationId("1938471029384759001");
        vo.setStatus("PENDING");
        vo.setExpiresAt("2026-12-26 06:00:00");
        return vo;
    }

    // ===================== 12.1 列表 =====================

    @Test
    void listWorkItems_pageSizeTooLargeReturnsA0403() throws Exception {
        mockMvc.perform(get("/api/work_items").param("pageSize", "200"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    @Test
    void listWorkItems_unsupportedSortByReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/work_items").param("sortBy", "priority"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void listWorkItems_invalidViewReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/work_items").param("view", "company"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void listWorkItems_invalidRepeatedStatusReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/work_items")
                        .param("status", "TODO", "ARCHIVED"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"))
                .andExpect(jsonPath("$.errorMessage").value(containsString("status")));
    }

    @Test
    void listWorkItems_repeatedStatusAndSortReachService() throws Exception {
        mockMvc.perform(get("/api/work_items")
                        .param("view", "mine")
                        .param("status", "TODO", "DOING")
                        .param("sortBy", "dueTime")
                        .param("sortOrder", "ASC")
                        .param("dueBefore", "2026-12-31 00:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.list").isArray());
        ArgumentCaptor<WorkItemListQuery> captor = ArgumentCaptor.forClass(WorkItemListQuery.class);
        verify(workItemService).list(captor.capture());
        assertThat(captor.getValue().getStatus()).containsExactly("TODO", "DOING");
        assertThat(captor.getValue().getView()).isEqualTo("mine");
    }

    // ===================== 12.2 创建 =====================

    @Test
    void createWorkItem_validBodyReachesService() throws Exception {
        mockMvc.perform(post("/api/work_items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"整理周报\",\"description\":\"周五前\",\"dueTime\":\"2026-12-30 10:00:00\",\"priority\":\"HIGH\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.workItemId").value("w-1"))
                .andExpect(jsonPath("$.data.status").value("TODO"));
    }

    @Test
    void createWorkItem_missingTitleReturnsA0401() throws Exception {
        mockMvc.perform(post("/api/work_items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"没有标题\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void createWorkItem_invalidPriorityReturnsA0402() throws Exception {
        mockMvc.perform(post("/api/work_items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"整理周报\",\"priority\":\"CRITICAL\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void createWorkItem_titleTooLongReturnsA0403() throws Exception {
        String body = "{\"title\":\"" + "a".repeat(121) + "\"}";
        mockMvc.perform(post("/api/work_items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    // ===================== 12.3 看板 / 12.5 详情路由 =====================

    @Test
    void boardRouteWinsOverWorkItemIdPathVariable() throws Exception {
        mockMvc.perform(get("/api/work_items/board"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.columns").isArray());
        mockMvc.perform(get("/api/work_items/1938471029384751001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.workItemId").value("1938471029384751001"));
    }

    @Test
    void board_invalidViewReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/work_items/board").param("view", "all"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    // ===================== 12.4 提取 =====================

    @Test
    void extractWorkItems_invalidSourceTypeReturnsA0402() throws Exception {
        mockMvc.perform(post("/api/work_item_extractions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"AUDIO\",\"text\":\"内容\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void extractWorkItems_textTooLongReturnsA0403() throws Exception {
        String body = "{\"sourceType\":\"TEXT\",\"text\":\"" + "a".repeat(5001) + "\"}";
        mockMvc.perform(post("/api/work_item_extractions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    @Test
    void extractWorkItems_validBodyReturns202() throws Exception {
        mockMvc.perform(post("/api/work_item_extractions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"TEXT\",\"text\":\"周五前完成周报\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.taskId").value("1938471029384760001"))
                .andExpect(jsonPath("$.data.status").value("CREATED"));
    }

    // ===================== 12.6 修改 / 12.7 状态 =====================

    @Test
    void updateWorkItem_missingVersionReturnsA0401() throws Exception {
        mockMvc.perform(put("/api/work_items/w1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新标题\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void updateWorkItem_presenceFlagsTrackProvidedFields() throws Exception {
        mockMvc.perform(put("/api/work_items/w1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"title\":\"新标题\",\"dueTime\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.workItemId").value("w1"));
        ArgumentCaptor<UpdateWorkItemRequest> captor = ArgumentCaptor.forClass(UpdateWorkItemRequest.class);
        verify(workItemService).update(anyString(), captor.capture());
        UpdateWorkItemRequest request = captor.getValue();
        assertThat(request.isTitleSet()).isTrue();
        assertThat(request.isDueTimeSet()).isTrue();
        assertThat(request.getDueTime()).isNull();
        assertThat(request.isDescriptionSet()).isFalse();
        assertThat(request.isOwnerIdSet()).isFalse();
        assertThat(request.isPrioritySet()).isFalse();
    }

    @Test
    void updateStatus_invalidStatusReturnsA0402() throws Exception {
        mockMvc.perform(put("/api/work_items/w1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"FINISHED\",\"version\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void updateStatus_missingVersionReturnsA0401() throws Exception {
        mockMvc.perform(put("/api/work_items/w1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void updateStatus_validBodyReachesService() throws Exception {
        mockMvc.perform(put("/api/work_items/w1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DOING\",\"version\":1,\"comment\":\"开始处理\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.workItemId").value("w1"));
    }

    // ===================== 12.8 删除 =====================

    @Test
    void deleteWorkItem_reachesService() throws Exception {
        mockMvc.perform(delete("/api/work_items/w1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.workItemId").value("w1"))
                .andExpect(jsonPath("$.data.deleted").value(true));
    }

    // ===================== 12.9 评论列表 / 12.10 添加评论 =====================

    @Test
    void comments_unsupportedSortByReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/work_items/w1/comments").param("sortBy", "content"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void comments_validQueryReachesService() throws Exception {
        mockMvc.perform(get("/api/work_items/w1/comments")
                        .param("pageNum", "1")
                        .param("pageSize", "20")
                        .param("sortBy", "createdAt")
                        .param("sortOrder", "ASC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.list").isArray());
    }

    @Test
    void addComment_blankContentReturnsA0401() throws Exception {
        mockMvc.perform(post("/api/work_items/w1/comments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void addComment_contentTooLongReturnsA0403() throws Exception {
        mockMvc.perform(post("/api/work_items/w1/comments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"" + "a".repeat(1001) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    @Test
    void addComment_validBodyReachesService() throws Exception {
        mockMvc.perform(post("/api/work_items/w1/comments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"收到\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.commentId").value("c-1"))
                .andExpect(jsonPath("$.data.workItemId").value("w1"));
    }

    // ===================== 12.11 同步 =====================

    @Test
    void syncWorkItems_emptyListReturnsA0401() throws Exception {
        mockMvc.perform(post("/api/work_item_syncs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workItemIds\":[],\"target\":\"FEISHU_TASK\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void syncWorkItems_moreThan50ItemsReturnsA0403() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            ids.add("\"w" + i + "\"");
        }
        mockMvc.perform(post("/api/work_item_syncs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workItemIds\":[" + String.join(",", ids) + "],\"target\":\"FEISHU_TASK\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    @Test
    void syncWorkItems_invalidTargetReturnsA0402() throws Exception {
        mockMvc.perform(post("/api/work_item_syncs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workItemIds\":[\"w1\"],\"target\":\"OTHER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void syncWorkItems_validBodyReturns202() throws Exception {
        mockMvc.perform(post("/api/work_item_syncs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workItemIds\":[\"w1\",\"w2\"],\"target\":\"FEISHU_TASK\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.confirmationId").value("1938471029384759001"))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }
}
