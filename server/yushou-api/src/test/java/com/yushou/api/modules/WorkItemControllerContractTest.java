package com.yushou.api.modules;

import com.yushou.api.modules.support.ContractTestSupport;
import com.yushou.api.modules.workitem.controller.WorkItemController;
import com.yushou.api.modules.workitem.service.impl.WorkItemServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 任务协同模块（12.1~12.11）契约测试：枚举/范围校验、路由优先级（board 与 {workItemId}）、
 * 排序白名单与未实现占位行为。
 */
class WorkItemControllerContractTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = ContractTestSupport.mockMvc(new WorkItemController(new WorkItemServiceImpl()));
    }

    @Test
    void createWorkItem_validBodyReachesServiceStub() throws Exception {
        mockMvc.perform(post("/api/work_items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"整理周报\",\"description\":\"周五前\",\"dueTime\":\"2026-12-30 10:00:00\",\"priority\":\"HIGH\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 12.2 POST /api/work_items"));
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
    void listWorkItems_repeatedStatusAndSortReachServiceStub() throws Exception {
        mockMvc.perform(get("/api/work_items")
                        .param("view", "mine")
                        .param("status", "TODO", "DOING")
                        .param("sortBy", "dueTime")
                        .param("sortOrder", "ASC")
                        .param("dueBefore", "2026-12-31 00:00:00"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 12.1 GET /api/work_items"));
    }

    @Test
    void boardRouteWinsOverWorkItemIdPathVariable() throws Exception {
        mockMvc.perform(get("/api/work_items/board"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 12.3 GET /api/work_items/board"));
        mockMvc.perform(get("/api/work_items/1938471029384751001"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 12.5 GET /api/work_items/{workItemId}"));
    }

    @Test
    void board_invalidViewReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/work_items/board").param("view", "all"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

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
    void extractWorkItems_validBodyReachesServiceStub() throws Exception {
        mockMvc.perform(post("/api/work_item_extractions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"TEXT\",\"text\":\"周五前完成周报\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 12.4 POST /api/work_item_extractions"));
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
    void deleteWorkItem_reachesServiceStub() throws Exception {
        mockMvc.perform(delete("/api/work_items/w1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 12.8 DELETE /api/work_items/{workItemId}"));
    }

    @Test
    void comments_unsupportedSortByReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/work_items/w1/comments").param("sortBy", "content"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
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
    void syncWorkItems_validBodyReachesServiceStub() throws Exception {
        mockMvc.perform(post("/api/work_item_syncs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workItemIds\":[\"w1\",\"w2\"],\"target\":\"FEISHU_TASK\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 12.11 POST /api/work_item_syncs"));
    }

    @Test
    void listWorkItems_invalidRepeatedStatusReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/work_items")
                        .param("status", "TODO", "ARCHIVED"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"))
                .andExpect(jsonPath("$.errorMessage").value(containsString("status")));
    }
}
