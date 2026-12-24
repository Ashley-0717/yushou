package com.yushou.api.modules;

import com.yushou.api.modules.schedule.controller.ScheduleController;
import com.yushou.api.modules.schedule.service.impl.ScheduleServiceImpl;
import com.yushou.api.modules.support.ContractTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 日程模块（11.1~11.9）契约测试：必填/范围参数错误码、排序白名单、未实现占位行为。
 */
class ScheduleControllerContractTest {

    private static final String FROM = "2026-12-01 00:00:00";
    private static final String TO = "2026-12-31 00:00:00";

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = ContractTestSupport.mockMvc(new ScheduleController(new ScheduleServiceImpl()));
    }

    @Test
    void createDraft_textTooLongReturnsA0403() throws Exception {
        String body = "{\"text\":\"" + "a".repeat(501) + "\"}";
        mockMvc.perform(post("/api/schedule_drafts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    @Test
    void createDraft_tooManyAttendeesReturnsA0403() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            ids.add("\"u" + i + "\"");
        }
        mockMvc.perform(post("/api/schedule_drafts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"评审\",\"attendeeUserIds\":[" + String.join(",", ids) + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    @Test
    void updateDraft_missingVersionReturnsA0401() throws Exception {
        mockMvc.perform(put("/api/schedule_drafts/d1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新标题\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void submitCreate_missingDraftIdReturnsA0401() throws Exception {
        mockMvc.perform(post("/api/schedules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void updateSchedule_missingVersionReturnsA0401() throws Exception {
        mockMvc.perform(put("/api/schedules/s1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"改期\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void listSchedules_missingRequiredTimeRangeReturnsA0401() throws Exception {
        mockMvc.perform(get("/api/schedules").param("startTime", FROM))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"))
                .andExpect(jsonPath("$.errorMessage").value(containsString("endTime")));
    }

    @Test
    void listSchedules_unsupportedSortByReturnsA0402() throws Exception {
        mockMvc.perform(get("/api/schedules")
                        .param("startTime", FROM)
                        .param("endTime", TO)
                        .param("sortBy", "createdAt"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void listSchedules_validQueryReachesServiceStub() throws Exception {
        mockMvc.perform(get("/api/schedules")
                        .param("startTime", FROM)
                        .param("endTime", TO)
                        .param("sortBy", "startTime")
                        .param("sortOrder", "ASC"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 11.4 GET /api/schedules"));
    }

    @Test
    void freeBusy_moreThan20UserIdsReturnsA0403() throws Exception {
        String[] ids = new String[21];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = "u" + i;
        }
        mockMvc.perform(get("/api/free_busy")
                        .param("userIds", ids)
                        .param("startTime", FROM)
                        .param("endTime", TO))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
    }

    @Test
    void freeBusy_missingUserIdsReturnsA0401() throws Exception {
        mockMvc.perform(get("/api/free_busy")
                        .param("startTime", FROM)
                        .param("endTime", TO))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void freeBusy_validQueryReachesServiceStub() throws Exception {
        mockMvc.perform(get("/api/free_busy")
                        .param("userIds", "u1", "u2")
                        .param("startTime", FROM)
                        .param("endTime", TO))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 11.8 GET /api/free_busy"));
    }

    @Test
    void roomAvailability_missingTimeRangeReturnsA0401() throws Exception {
        mockMvc.perform(get("/api/meeting_rooms/availability"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void roomAvailability_validQueryReachesServiceStub() throws Exception {
        mockMvc.perform(get("/api/meeting_rooms/availability")
                        .param("startTime", FROM)
                        .param("endTime", TO)
                        .param("minCapacity", "6"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 11.9 GET /api/meeting_rooms/availability"));
    }
}
