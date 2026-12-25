package com.yushou.api.modules;

import com.yushou.api.modules.meeting.controller.MeetingController;
import com.yushou.api.modules.meeting.service.impl.MeetingServiceImpl;
import com.yushou.api.modules.support.ContractTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 会议模块（10.1~10.11）契约测试：参数校验错误码、分页/排序边界、统一信封与未实现占位行为。
 */
class MeetingControllerContractTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = ContractTestSupport.mockMvc(new MeetingController(new MeetingServiceImpl()));
    }

    private static final String VALID_CREATE_BODY = """
            {
              "title": "产品评审会",
              "startTime": "2026-12-30 06:00:00",
              "endTime": "2026-12-30 07:00:00",
              "location": "会议室 A",
              "agenda": "评审 V2 范围",
              "participantUserIds": ["1938471029384751008"],
              "participantEmails": ["guest@example.com"],
              "templateId": "tpl-1"
            }
            """;

    @Test
    void createMeeting_validBodyPassesBindingThenReturnsNotImplementedEnvelope() throws Exception {
        mockMvc.perform(post("/api/meetings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 10.1 POST /api/meetings"))
                .andExpect(jsonPath("$.userTip").value("当前部分功能暂时受限，其他功能仍可使用。"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @Test
    void createMeeting_blankTitleReturnsA0401() throws Exception {
        mockMvc.perform(post("/api/meetings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"  \",\"startTime\":\"2026-12-30 06:00:00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"))
                .andExpect(jsonPath("$.errorMessage").value(containsString("title")))
                .andExpect(jsonPath("$.userTip").value("请补全必填信息后重试。"));
    }

    @Test
    void createMeeting_titleTooLongReturnsA0403() throws Exception {
        String body = "{\"title\":\"" + "a".repeat(101) + "\",\"startTime\":\"2026-12-30 06:00:00\"}";
        mockMvc.perform(post("/api/meetings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    @Test
    void createMeeting_invalidEmailReturnsA0402() throws Exception {
        mockMvc.perform(post("/api/meetings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"评审\",\"startTime\":\"2026-12-30 06:00:00\",\"participantEmails\":[\"not-an-email\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void createMeeting_malformedTimeReturnsA0402() throws Exception {
        mockMvc.perform(post("/api/meetings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"评审\",\"startTime\":\"2026/12/30 06:00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void listMeetings_pageSizeOver100ReturnsA0403() throws Exception {
        mockMvc.perform(get("/api/meetings").param("pageSize", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    @Test
    void listMeetings_pageNumBelowOneIsClampedAndReachesService() throws Exception {
        mockMvc.perform(get("/api/meetings").param("pageNum", "0").param("pageSize", "20"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 10.2 GET /api/meetings"));
    }

    @Test
    void listMeetings_unsupportedSortByReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/meetings").param("sortBy", "title"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void listMeetings_unsupportedSortOrderReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/meetings").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void listMeetings_invalidStatusFilterReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/meetings").param("status", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void listMeetings_acceptsDocumentedSortFieldsAndTimeFilters() throws Exception {
        mockMvc.perform(get("/api/meetings")
                        .param("sortBy", "startTime")
                        .param("sortOrder", "DESC")
                        .param("startTimeFrom", "2026-12-01 00:00:00")
                        .param("startTimeTo", "2026-12-31 23:59:59")
                        .param("pageNum", "1")
                        .param("pageSize", "20"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"));
    }

    @Test
    void minuteVersions_rejectsSortFieldOutsideWhitelist() throws Exception {
        mockMvc.perform(get("/api/meetings/m1/minutes/versions").param("sortBy", "createdAt"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void updateMinutes_missingVersionReturnsA0401() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/meetings/m1/minutes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"summary\":\"新摘要\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void distributeMinutes_emptyChannelsReturnsA0401() throws Exception {
        mockMvc.perform(post("/api/meetings/m1/distributions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutesVersion\":1,\"channels\":[],\"recipientUserIds\":[\"u1\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void startTranscription_invalidSourceReturnsA0402() throws Exception {
        mockMvc.perform(post("/api/meetings/m1/transcriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"AUDIO_UPLOAD\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void startTranscription_tooManyHotWordsReturnsA0403() throws Exception {
        String hotWords = "[" + String.join(",", java.util.Collections.nCopies(51, "\"热词\"")) + "]";
        mockMvc.perform(post("/api/meetings/m1/transcriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"FEISHU_MINUTES\",\"minutesToken\":\"tok\",\"hotWords\":" + hotWords + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }
}
