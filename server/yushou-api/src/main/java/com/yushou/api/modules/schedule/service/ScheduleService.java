package com.yushou.api.modules.schedule.service;

import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.schedule.dto.CreateScheduleDraftRequest;
import com.yushou.api.modules.schedule.dto.CreateScheduleRequest;
import com.yushou.api.modules.schedule.dto.CreateMeetingRoomRequest;
import com.yushou.api.modules.schedule.dto.FreeBusyQuery;
import com.yushou.api.modules.schedule.dto.RoomAvailabilityQuery;
import com.yushou.api.modules.schedule.dto.ScheduleListQuery;
import com.yushou.api.modules.schedule.dto.UpdateScheduleDraftRequest;
import com.yushou.api.modules.schedule.dto.UpdateScheduleRequest;
import com.yushou.api.modules.schedule.vo.FreeBusyVO;
import com.yushou.api.modules.schedule.vo.MeetingRoomVO;
import com.yushou.api.modules.schedule.vo.RoomAvailabilityVO;
import com.yushou.api.modules.schedule.vo.ScheduleCalendarVO;
import com.yushou.api.modules.schedule.vo.ScheduleDraftVO;
import com.yushou.api.modules.schedule.vo.ScheduleVO;
import com.yushou.common.api.PageResult;

import java.util.List;

/**
 * 第十一章 日程管理（11.1~11.9）业务接口。
 */
public interface ScheduleService {

    /** 11.1 自然语言/结构化解析草稿并做冲突检测 */
    ScheduleDraftVO createDraft(CreateScheduleDraftRequest request);

    /** 11.2 修改草稿并重新检测（version 乐观锁，草稿 7 天过期 A0420） */
    ScheduleDraftVO updateDraft(String draftId, UpdateScheduleDraftRequest request);

    /** 11.3 从 READY 草稿创建日程（两步确认 202；ConfirmationPort 创建 CALENDAR_CREATE） */
    ConfirmationRefVO submitCreate(CreateScheduleRequest request);

    /** 11.4 日程列表（跨度 ≤62 天，仅返回当前用户可见日程） */
    PageResult<ScheduleVO> list(ScheduleListQuery query);

    /** 11.5 日程详情 */
    ScheduleVO detail(String scheduleId);

    /** 11.6 修改日程（两步确认 202；CALENDAR_UPDATE） */
    ConfirmationRefVO update(String scheduleId, UpdateScheduleRequest request);

    /** 11.7 取消日程（两步确认 202；CALENDAR_DELETE，不直接删） */
    ConfirmationRefVO cancel(String scheduleId);

    /** 11.13 删除日程（物理删除；同步删除飞书日历事件） */
    void deleteSchedule(String scheduleId);

    /** 11.8 忙闲查询（只返回占用时段） */
    FreeBusyVO freeBusy(FreeBusyQuery query);

    /** 11.9 会议室可用性（V1.0 未接入数据源时 sourceStatus=UNAVAILABLE、rooms=[]） */
    RoomAvailabilityVO roomAvailability(RoomAvailabilityQuery query);

    /** 11.10 日历聚合（周/月/年视图）：WEEK/MONTH 返回轻量日程与 dailyCounts，YEAR 仅返回 counts */
    ScheduleCalendarVO calendar(String view, String anchorDate, String timeZone);

    /** 11.11 会议位置列表（创建/编辑日程下拉选择） */
    List<MeetingRoomVO> listMeetingRooms();

    /** 11.12 新增会议位置 */
    MeetingRoomVO createMeetingRoom(CreateMeetingRoomRequest request);
}
