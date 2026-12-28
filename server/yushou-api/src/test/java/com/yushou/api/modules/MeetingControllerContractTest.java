package com.yushou.api.modules;

import com.yushou.api.modules.meeting.controller.MeetingController;
import com.yushou.api.modules.meeting.dto.CreateMeetingRequest;
import com.yushou.api.modules.meeting.dto.MeetingListQuery;
import com.yushou.api.modules.meeting.service.MeetingService;
import com.yushou.api.modules.meeting.vo.MeetingVO;
import com.yushou.api.modules.support.ContractTestSupport;
import com.yushou.common.api.PageResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 会议模块（10.1~10.11）契约测试：参数校验错误码、分页/排序边界、统一信封；
 * Service 用 Mockito 桩替换，验证合法请求能通过绑定与校验到达业务层。
 */
class MeetingControllerContractTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        MeetingService meetingService = mock(MeetingService.class);
        when(meetingService.create(any(CreateMeetingRequest.class))).thenAnswer(invocation -> {
            CreateMeetingRequest request = invocation.getArgument(0);
            MeetingVO vo = new MeetingVO();
            vo.setMeetingId("1980000000000000001");
            vo.setTitle(request.getTitle());
            vo.setStatus("CREATED");
            return vo;
        });
        when(meetingService.list(any(MeetingListQuery.class))).thenAnswer(invocation -> {
            MeetingListQuery query = invocation.getArgument(0);
            return PageResult.of(List.of(), 0, query);
        });
        mockMvc = ContractTestSupport.mockMvc(new MeetingController(meetingService));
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
    void createMeeting_validBodyPassesBindingAndReachesService() throws Exception {
        mockMvc.perform(post("/api/meetings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.meetingId").value("1980000000000000001"))
                .andExpect(jsonPath("$.data.title").value("产品评审会"))
                .andExpect(jsonPath("$.data.status").value("CREATED"));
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
    void createMeeting_isoTTimeAcceptedForCompatibility() throws Exception {
        mockMvc.perform(post("/api/meetings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"评审\",\"startTime\":\"2026-12-30T06:00:00\",\"agenda\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.meetingId").value("1980000000000000001"));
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
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.pageNum").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.list").isArray());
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
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.pageNum").value(1));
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
