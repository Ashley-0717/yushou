package com.yushou.api.modules;

import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.schedule.controller.ScheduleController;
import com.yushou.api.modules.schedule.dto.CreateMeetingRoomRequest;
import com.yushou.api.modules.schedule.dto.CreateScheduleDraftRequest;
import com.yushou.api.modules.schedule.dto.CreateScheduleRequest;
import com.yushou.api.modules.schedule.dto.FreeBusyQuery;
import com.yushou.api.modules.schedule.dto.RoomAvailabilityQuery;
import com.yushou.api.modules.schedule.dto.ScheduleListQuery;
import com.yushou.api.modules.schedule.dto.UpdateScheduleDraftRequest;
import com.yushou.api.modules.schedule.dto.UpdateScheduleRequest;
import com.yushou.api.modules.schedule.service.ScheduleService;
import com.yushou.api.modules.schedule.vo.FreeBusyVO;
import com.yushou.api.modules.schedule.vo.MeetingRoomVO;
import com.yushou.api.modules.schedule.vo.RoomAvailabilityVO;
import com.yushou.api.modules.schedule.vo.ScheduleDraftVO;
import com.yushou.api.modules.schedule.vo.ScheduleVO;
import com.yushou.api.modules.support.ContractTestSupport;
import com.yushou.common.api.PageResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 日程模块（11.1~11.9）契约测试：参数校验错误码、分页/排序白名单、202 语义与统一信封；
 * Service 用 Mockito 桩替换（真实业务逻辑见 ScheduleServiceImplTest），验证合法请求能通过绑定与校验到达业务层。
 */
class ScheduleControllerContractTest {

    private static final String FROM = "2026-12-01 00:00:00";
    private static final String TO = "2026-12-31 00:00:00";

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ScheduleService scheduleService = mock(ScheduleService.class);
        when(scheduleService.createDraft(any(CreateScheduleDraftRequest.class))).thenAnswer(invocation -> {
            ScheduleDraftVO vo = new ScheduleDraftVO();
            vo.setDraftId("1938471029384758001");
            vo.setSource("NATURAL_LANGUAGE");
            vo.setStatus("READY");
            vo.setVersion(0);
            return vo;
        });
        when(scheduleService.updateDraft(anyString(), any(UpdateScheduleDraftRequest.class))).thenAnswer(invocation -> {
            ScheduleDraftVO vo = new ScheduleDraftVO();
            vo.setDraftId(invocation.getArgument(0));
            vo.setStatus("READY");
            vo.setVersion(1);
            return vo;
        });
        when(scheduleService.submitCreate(any(CreateScheduleRequest.class))).thenAnswer(invocation -> confirmationRef());
        when(scheduleService.list(any(ScheduleListQuery.class))).thenAnswer(invocation -> {
            ScheduleListQuery query = invocation.getArgument(0);
            return PageResult.of(List.of(), 0, query);
        });
        when(scheduleService.detail(anyString())).thenAnswer(invocation -> {
            ScheduleVO vo = new ScheduleVO();
            vo.setScheduleId(invocation.getArgument(0));
            vo.setTitle("产品评审");
            return vo;
        });
        when(scheduleService.update(anyString(), any(UpdateScheduleRequest.class))).thenAnswer(invocation -> confirmationRef());
        when(scheduleService.cancel(anyString())).thenAnswer(invocation -> confirmationRef());
        when(scheduleService.freeBusy(any(FreeBusyQuery.class))).thenAnswer(invocation -> new FreeBusyVO());
        when(scheduleService.roomAvailability(any(RoomAvailabilityQuery.class))).thenAnswer(invocation -> {
            RoomAvailabilityVO vo = new RoomAvailabilityVO();
            vo.setSourceStatus("UNAVAILABLE");
            vo.setRooms(new ArrayList<>());
            return vo;
        });
        when(scheduleService.listMeetingRooms()).thenAnswer(invocation -> {
            MeetingRoomVO vo = new MeetingRoomVO();
            vo.setRoomId("101");
            vo.setName("会议室A");
            vo.setAvailableFlag(true);
            return List.of(vo);
        });
        when(scheduleService.createMeetingRoom(any(CreateMeetingRoomRequest.class))).thenAnswer(invocation -> {
            CreateMeetingRoomRequest request = invocation.getArgument(0);
            MeetingRoomVO vo = new MeetingRoomVO();
            vo.setRoomId("102");
            vo.setName(request.getName() == null ? "" : request.getName().trim());
            vo.setAvailableFlag(true);
            return vo;
        });
        mockMvc = ContractTestSupport.mockMvc(new ScheduleController(scheduleService));
    }

    private static ConfirmationRefVO confirmationRef() {
        ConfirmationRefVO vo = new ConfirmationRefVO();
        vo.setConfirmationId("1938471029384759001");
        vo.setStatus("PENDING");
        vo.setExpiresAt("2026-12-26 07:50:00");
        return vo;
    }

    // ===================== 11.1 / 11.2 草稿 =====================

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
    void createDraft_validBodyPassesBindingAndReachesService() throws Exception {
        mockMvc.perform(post("/api/schedule_drafts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"明天下午两点和产品部评审，会议室 A，提前 15 分钟提醒\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.draftId").value("1938471029384758001"))
                .andExpect(jsonPath("$.data.status").value("READY"));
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
    void updateDraft_validBodyReachesService() throws Exception {
        mockMvc.perform(put("/api/schedule_drafts/1938471029384758001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"title\":\"产品评审\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.version").value(1));
    }

    // ===================== 11.3 提交创建（202） =====================

    @Test
    void submitCreate_missingDraftIdReturnsA0401() throws Exception {
        mockMvc.perform(post("/api/schedules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void submitCreate_validBodyReturns202ConfirmationRef() throws Exception {
        mockMvc.perform(post("/api/schedules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"draftId\":\"1938471029384758001\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.confirmationId").value("1938471029384759001"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.expiresAt").value("2026-12-26 07:50:00"));
    }

    // ===================== 11.4 / 11.5 列表与详情 =====================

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
    void listSchedules_validQueryReachesService() throws Exception {
        mockMvc.perform(get("/api/schedules")
                        .param("startTime", FROM)
                        .param("endTime", TO)
                        .param("sortBy", "startTime")
                        .param("sortOrder", "ASC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.list").isArray());
    }

    @Test
    void detailSchedule_validPathReachesService() throws Exception {
        mockMvc.perform(get("/api/schedules/1938471029384758002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduleId").value("1938471029384758002"))
                .andExpect(jsonPath("$.data.title").value("产品评审"));
    }

    // ===================== 11.6 / 11.7 修改与取消（202） =====================

    @Test
    void updateSchedule_missingVersionReturnsA0401() throws Exception {
        mockMvc.perform(put("/api/schedules/s1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"改期\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void updateSchedule_validBodyReturns202() throws Exception {
        mockMvc.perform(put("/api/schedules/1938471029384758002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"title\":\"改期评审\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.confirmationId").value("1938471029384759001"))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    @Test
    void cancelSchedule_returns202() throws Exception {
        mockMvc.perform(delete("/api/schedules/1938471029384758002"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.confirmationId").value("1938471029384759001"))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    // ===================== 11.8 / 11.9 忙闲与会议室 =====================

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
    void freeBusy_validQueryReachesService() throws Exception {
        mockMvc.perform(get("/api/free_busy")
                        .param("userIds", "u1", "u2")
                        .param("startTime", FROM)
                        .param("endTime", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.timeZone").value("GMT"))
                .andExpect(jsonPath("$.data.users").isArray());
    }

    @Test
    void roomAvailability_missingTimeRangeReturnsA0401() throws Exception {
        mockMvc.perform(get("/api/meeting_rooms/availability"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void roomAvailability_validQueryReachesService() throws Exception {
        mockMvc.perform(get("/api/meeting_rooms/availability")
                        .param("startTime", FROM)
                        .param("endTime", TO)
                        .param("minCapacity", "6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.sourceStatus").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.data.rooms").isArray());
    }

    @Test
    void listMeetingRooms_returnsArray() throws Exception {
        mockMvc.perform(get("/api/meeting_rooms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data[0].roomId").value("101"))
                .andExpect(jsonPath("$.data[0].name").value("会议室A"));
    }

    @Test
    void createMeetingRoom_blankNameReturnsA0403() throws Exception {
        mockMvc.perform(post("/api/meeting_rooms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createMeetingRoom_validNameReachesService() throws Exception {
        mockMvc.perform(post("/api/meeting_rooms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"谈判室\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.name").value("谈判室"));
    }
}
