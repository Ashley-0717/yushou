package com.yushou.api.document.controller;

import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.document.dto.DocumentSummaryDetailView;
import com.yushou.api.document.dto.DocumentSummaryView;
import com.yushou.api.document.dto.TaskAcceptedResponse;
import com.yushou.api.document.service.DocumentService;
import com.yushou.api.document.service.DocumentTaskService;
import com.yushou.api.framework.web.TraceIdFilter;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DocumentControllerTest {

    private DocumentService documentService;
    private DocumentTaskService taskService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        documentService = mock(DocumentService.class);
        taskService = mock(DocumentTaskService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new DocumentController(documentService, taskService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter())
                .build();
    }

    @Test
    void latestSummaryReturnsPersistedSummary() throws Exception {
        when(documentService.latestSummary("123")).thenReturn(new DocumentSummaryDetailView(
                "123", true, "《合同》文档摘要", List.of(Map.of("index", 1, "pageNo", 2, "quote", "付款条款")),
                "付款条款", "", "9001", "2026-12-29 01:00:00", "2026-12-29 01:00:00"));

        mockMvc.perform(get("/api/documents/123/summaries/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.documentId").value("123"))
                .andExpect(jsonPath("$.data.hasSummary").value(true))
                .andExpect(jsonPath("$.data.summary").value("《合同》文档摘要"))
                .andExpect(jsonPath("$.data.citations[0].pageNo").value(2))
                .andExpect(jsonPath("$.data.taskId").value("9001"));
    }

    @Test
    void latestSummaryReturnsEmptyShapeWhenNotGenerated() throws Exception {
        when(documentService.latestSummary("123")).thenReturn(DocumentSummaryDetailView.empty("123"));

        mockMvc.perform(get("/api/documents/123/summaries/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.hasSummary").value(false))
                .andExpect(jsonPath("$.data.summary").value(""))
                .andExpect(jsonPath("$.data.citations").isArray());
    }

    @Test
    void latestSummaryPropagatesNotFoundErrorCode() throws Exception {
        when(documentService.latestSummary("404")).thenThrow(new BizException(ErrorCode.NOT_FOUND, "document not found"));

        mockMvc.perform(get("/api/documents/404/summaries/latest"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("A0420"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void listIncludesHasSummaryFlag() throws Exception {
        when(documentService.list(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(PageResult.of(1, 20, 1, List.of(new DocumentSummaryView(
                        "123", "合同.docx", "f1", "DOCX", 1024L, "L2", "PARSED", "INDEXED",
                        2, 3, List.of(), "u1", "张三", 1,
                        "2026-12-29 01:00:00", "2026-12-29 01:00:00", true))));

        mockMvc.perform(get("/api/documents").param("pageNum", "1").param("pageSize", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list[0].documentId").value("123"))
                .andExpect(jsonPath("$.data.list[0].hasSummary").value(true));
    }

    @Test
    void summarizeReturnsAcceptedTask() throws Exception {
        when(taskService.summarize(eq("123"), any())).thenReturn(new TaskAcceptedResponse("9001", "CREATED"));

        mockMvc.perform(post("/api/documents/123/summaries")
                        .contentType("application/json")
                        .content("{\"focus\":\"付款条款\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.taskId").value("9001"))
                .andExpect(jsonPath("$.data.status").value("CREATED"));
    }
}
