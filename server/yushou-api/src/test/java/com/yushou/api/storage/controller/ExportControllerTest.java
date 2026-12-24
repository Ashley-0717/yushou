package com.yushou.api.storage.controller;

import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.storage.dto.ExportCreateResponse;
import com.yushou.api.storage.dto.ExportTaskResponse;
import com.yushou.api.storage.service.ExportService;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ExportControllerTest {

    private ExportService exportService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        exportService = mock(ExportService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new ExportController(exportService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void createReturns202WithPendingTask() throws Exception {
        when(exportService.create(any())).thenReturn(new ExportCreateResponse("1938471029384759001", "PENDING"));
        mockMvc.perform(post("/api/exports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"TASK_RESULT\",\"sourceId\":\"123\",\"format\":\"XLSX\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.exportId").value("1938471029384759001"))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    @Test
    void getReturnsExportTaskDetail() throws Exception {
        ExportTaskResponse task = new ExportTaskResponse("1938471029384759001", "TASK_RESULT", "123", "XLSX",
                "", "SUCCEEDED", "777", "task_result.xlsx", 2048L, "https://example.com/dl",
                Map.of(), LocalDateTime.of(2026, 12, 24, 10, 0, 0), LocalDateTime.of(2026, 12, 24, 10, 0, 5));
        when(exportService.get(9001L)).thenReturn(task);
        mockMvc.perform(get("/api/exports/9001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.exportId").value("1938471029384759001"))
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.fileId").value("777"))
                .andExpect(jsonPath("$.data.downloadUrl").value("https://example.com/dl"));
    }

    @Test
    void getMissingTaskMapsToA0420() throws Exception {
        when(exportService.get(404L)).thenThrow(BizException.notFound("export task not found: 404"));
        mockMvc.perform(get("/api/exports/404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("A0420"));
    }
}
