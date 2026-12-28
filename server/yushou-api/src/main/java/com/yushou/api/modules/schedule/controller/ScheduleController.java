package com.yushou.api.modules.schedule.controller;

import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.api.modules.common.vo.ConfirmationRefVO;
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
import com.yushou.api.modules.schedule.vo.ScheduleCalendarVO;
import com.yushou.api.modules.schedule.vo.ScheduleDraftVO;
import com.yushou.api.modules.schedule.vo.ScheduleVO;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

/**
 * 第十一章 日程管理接口（11.1~11.9）。
 *
 * <p>写接口统一 {@link Idempotent}；读接口需要 schedule:read，写接口需要 schedule:manage。
 * 11.3/11.6/11.7 只创建确认单返回 202，不直接写飞书日历。</p>
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Validated
public class ScheduleController {

    /** 11.4 允许的排序字段 */
    private static final Set<String> SCHEDULE_SORT_FIELDS = PageQuery.allow("startTime");

    private final ScheduleService scheduleService;

    /** 11.1 创建日程草稿（解析 + 冲突检测） */
    @PostMapping("/schedule_drafts")
    @Idempotent
    @RequirePermissions("schedule:manage")
    public ApiResponse<ScheduleDraftVO> createDraft(@Valid @RequestBody CreateScheduleDraftRequest request) {
        return ApiResponse.ok(scheduleService.createDraft(request));
    }

    /** 11.2 修改草稿并重新检测 */
    @PutMapping("/schedule_drafts/{draftId}")
    @Idempotent
    @RequirePermissions("schedule:manage")
    public ApiResponse<ScheduleDraftVO> updateDraft(
            @PathVariable String draftId,
            @Valid @RequestBody UpdateScheduleDraftRequest request) {
        return ApiResponse.ok(scheduleService.updateDraft(draftId, request));
    }

    /** 11.3 提交创建日程（两步确认，202） */
    @PostMapping("/schedules")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Idempotent
    @RequirePermissions("schedule:manage")
    public ApiResponse<ConfirmationRefVO> submitCreate(@Valid @RequestBody CreateScheduleRequest request) {
        return ApiResponse.ok(scheduleService.submitCreate(request));
    }

    /** 11.4 查询日程列表 */
    @GetMapping("/schedules")
    @RequirePermissions("schedule:read")
    public ApiResponse<PageResult<ScheduleVO>> list(@Valid ScheduleListQuery query) {
        query.validate();
        query.requireAllowedSortBy(SCHEDULE_SORT_FIELDS);
        return ApiResponse.ok(scheduleService.list(query));
    }

    /** 11.10 日历聚合（周/月/年视图；YEAR 仅返回统计） */
    @GetMapping("/schedules/calendar")
    @RequirePermissions("schedule:read")
    public ApiResponse<ScheduleCalendarVO> calendar(
            @RequestParam(required = false) String view,
            @RequestParam(required = false) String anchorDate,
            @RequestParam(required = false) String timeZone) {
        return ApiResponse.ok(scheduleService.calendar(view, anchorDate, timeZone));
    }

    /** 11.5 日程详情 */
    @GetMapping("/schedules/{scheduleId}")
    @RequirePermissions("schedule:read")
    public ApiResponse<ScheduleVO> detail(@PathVariable String scheduleId) {
        return ApiResponse.ok(scheduleService.detail(scheduleId));
    }

    /** 11.6 修改日程（两步确认，202） */
    @PutMapping("/schedules/{scheduleId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Idempotent
    @RequirePermissions("schedule:manage")
    public ApiResponse<ConfirmationRefVO> update(
            @PathVariable String scheduleId,
            @Valid @RequestBody UpdateScheduleRequest request) {
        return ApiResponse.ok(scheduleService.update(scheduleId, request));
    }

    /** 11.7 取消日程（两步确认，202；不是直接删除） */
    @DeleteMapping("/schedules/{scheduleId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Idempotent
    @RequirePermissions("schedule:manage")
    public ApiResponse<ConfirmationRefVO> cancel(@PathVariable String scheduleId) {
        return ApiResponse.ok(scheduleService.cancel(scheduleId));
    }

    /** 11.13 删除日程（物理删除，直接生效；同步删除飞书日历事件） */
    @DeleteMapping("/schedules/{scheduleId}/permanent")
    @Idempotent
    @RequirePermissions("schedule:manage")
    public ApiResponse<Void> deletePermanent(@PathVariable String scheduleId) {
        scheduleService.deleteSchedule(scheduleId);
        return ApiResponse.ok();
    }

    /** 11.8 忙闲查询 */
    @GetMapping("/free_busy")
    @RequirePermissions("schedule:read")
    public ApiResponse<FreeBusyVO> freeBusy(@Valid FreeBusyQuery query) {
        return ApiResponse.ok(scheduleService.freeBusy(query));
    }

    /** 11.9 会议室可用性 */
    @GetMapping("/meeting_rooms/availability")
    @RequirePermissions("schedule:read")
    public ApiResponse<RoomAvailabilityVO> roomAvailability(@Valid RoomAvailabilityQuery query) {
        return ApiResponse.ok(scheduleService.roomAvailability(query));
    }

    /** 11.11 会议位置列表（创建/编辑日程下拉选择） */
    @GetMapping("/meeting_rooms")
    @RequirePermissions("schedule:read")
    public ApiResponse<List<MeetingRoomVO>> listMeetingRooms() {
        return ApiResponse.ok(scheduleService.listMeetingRooms());
    }

    /** 11.12 新增会议位置 */
    @PostMapping("/meeting_rooms")
    @Idempotent
    @RequirePermissions("schedule:manage")
    public ApiResponse<MeetingRoomVO> createMeetingRoom(@Valid @RequestBody CreateMeetingRoomRequest request) {
        return ApiResponse.ok(scheduleService.createMeetingRoom(request));
    }
}
