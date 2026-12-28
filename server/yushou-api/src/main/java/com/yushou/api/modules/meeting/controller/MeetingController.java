package com.yushou.api.modules.meeting.controller;

import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.common.vo.TaskAcceptedVO;
import com.yushou.api.modules.common.vo.TranscriptionAcceptedVO;
import com.yushou.api.modules.meeting.dto.CreateMeetingRequest;
import com.yushou.api.modules.meeting.dto.DistributeMinutesRequest;
import com.yushou.api.modules.meeting.dto.GenerateMinutesRequest;
import com.yushou.api.modules.meeting.dto.MeetingListQuery;
import com.yushou.api.modules.meeting.dto.StartTranscriptionRequest;
import com.yushou.api.modules.meeting.dto.UpdateMinutesRequest;
import com.yushou.api.modules.meeting.dto.UpdateSpeakersRequest;
import com.yushou.api.modules.meeting.service.MeetingService;
import com.yushou.api.modules.meeting.vo.MeetingVO;
import com.yushou.api.modules.meeting.vo.MinutesVO;
import com.yushou.api.modules.meeting.vo.MinutesVersionVO;
import com.yushou.api.modules.meeting.vo.SpeakerCorrectionVO;
import com.yushou.api.modules.meeting.vo.TranscriptVO;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;

import jakarta.validation.Valid;
import java.util.Set;

/**
 * 第十章 会议纪要接口（10.1~10.11）。
 *
 * <p>路由与出入参严格对齐《08_御助手接口设计文档_V1.0》第十章；写接口（POST/PUT/DELETE）
 * 统一 {@link Idempotent}（必须携带 Idempotency-Key），读接口需要 meeting:read、写接口需要 meeting:manage。
 * 所有业务逻辑委托 {@link MeetingService}，Controller 不注入 Mapper。</p>
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Validated
public class MeetingController {

    /** 10.2 允许的排序字段 */
    private static final Set<String> MEETING_SORT_FIELDS = PageQuery.allow("startTime", "createdAt");
    /** 10.10 允许的排序字段 */
    private static final Set<String> MINUTE_VERSION_SORT_FIELDS = PageQuery.allow("version");

    private final MeetingService meetingService;

    /** 10.1 创建会议 */
    @PostMapping("/meetings")
    @Idempotent
    @RequirePermissions("meeting:manage")
    public ApiResponse<MeetingVO> create(@Valid @RequestBody CreateMeetingRequest request) {
        return ApiResponse.ok(meetingService.create(request));
    }

    /** 10.2 会议列表 */
    @GetMapping("/meetings")
    @RequirePermissions("meeting:read")
    public ApiResponse<PageResult<MeetingVO>> list(@Valid MeetingListQuery query) {
        validatePage(query, MEETING_SORT_FIELDS);
        return ApiResponse.ok(meetingService.list(query));
    }

    /** 10.3 会议详情 */
    @GetMapping("/meetings/{meetingId}")
    @RequirePermissions("meeting:read")
    public ApiResponse<MeetingVO> detail(@PathVariable String meetingId) {
        return ApiResponse.ok(meetingService.detail(meetingId));
    }

    /** 10.4 发起语音转写（异步任务，202） */
    @PostMapping("/meetings/{meetingId}/transcriptions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Idempotent
    @RequirePermissions("meeting:manage")
    public ApiResponse<TranscriptionAcceptedVO> startTranscription(
            @PathVariable String meetingId,
            @Valid @RequestBody StartTranscriptionRequest request) {
        return ApiResponse.ok(meetingService.startTranscription(meetingId, request));
    }

    /** 10.5 查询转写结果 */
    @GetMapping("/meetings/{meetingId}/transcript")
    @RequirePermissions("meeting:read")
    public ApiResponse<TranscriptVO> transcript(@PathVariable String meetingId) {
        return ApiResponse.ok(meetingService.transcript(meetingId));
    }

    /** 10.6 校正发言人 */
    @PutMapping("/meetings/{meetingId}/transcript/speakers")
    @Idempotent
    @RequirePermissions("meeting:manage")
    public ApiResponse<SpeakerCorrectionVO> updateSpeakers(
            @PathVariable String meetingId,
            @Valid @RequestBody UpdateSpeakersRequest request) {
        return ApiResponse.ok(meetingService.updateSpeakers(meetingId, request));
    }

    /** 10.7 生成会议纪要（异步任务，202） */
    @PostMapping("/meetings/{meetingId}/minutes")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Idempotent
    @RequirePermissions("meeting:manage")
    public ApiResponse<TaskAcceptedVO> generateMinutes(
            @PathVariable String meetingId,
            @Valid @RequestBody GenerateMinutesRequest request) {
        return ApiResponse.ok(meetingService.generateMinutes(meetingId, request));
    }

    /** 10.8 查询当前纪要（未生成返回 status=NONE 结构） */
    @GetMapping("/meetings/{meetingId}/minutes")
    @RequirePermissions("meeting:read")
    public ApiResponse<MinutesVO> minutes(@PathVariable String meetingId) {
        return ApiResponse.ok(meetingService.minutes(meetingId));
    }

    /** 10.9 编辑纪要 */
    @PutMapping("/meetings/{meetingId}/minutes")
    @Idempotent
    @RequirePermissions("meeting:manage")
    public ApiResponse<MinutesVO> updateMinutes(
            @PathVariable String meetingId,
            @Valid @RequestBody UpdateMinutesRequest request) {
        return ApiResponse.ok(meetingService.updateMinutes(meetingId, request));
    }

    /** 10.10 纪要版本记录 */
    @GetMapping("/meetings/{meetingId}/minutes/versions")
    @RequirePermissions("meeting:read")
    public ApiResponse<PageResult<MinutesVersionVO>> minuteVersions(
            @PathVariable String meetingId, PageQuery pageQuery) {
        validatePage(pageQuery, MINUTE_VERSION_SORT_FIELDS);
        return ApiResponse.ok(meetingService.minuteVersions(meetingId, pageQuery));
    }

    /** 10.11 分发纪要（进入人工确认，202） */
    @PostMapping("/meetings/{meetingId}/distributions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Idempotent
    @RequirePermissions("meeting:manage")
    public ApiResponse<ConfirmationRefVO> distribute(
            @PathVariable String meetingId,
            @Valid @RequestBody DistributeMinutesRequest request) {
        return ApiResponse.ok(meetingService.distribute(meetingId, request));
    }

    /** 删除会议纪要（当前纪要及历史版本），用于已生成纪要列表的删除按钮 */
    @DeleteMapping("/meetings/{meetingId}/minutes")
    @Idempotent
    @RequirePermissions("meeting:manage")
    public ApiResponse<Void> deleteMinutes(@PathVariable String meetingId) {
        meetingService.deleteMinutes(meetingId);
        return ApiResponse.ok();
    }

    /** 统一校验分页和排序参数：pageSize 越界 A0403、非法 sortBy/sortOrder A0402。 */
    private static void validatePage(PageQuery query, Set<String> allowedSortBy) {
        query.validate();
        query.requireAllowedSortBy(allowedSortBy);
    }
}
