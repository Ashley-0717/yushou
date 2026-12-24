package com.yushou.api.modules.schedule.service.impl;

import com.yushou.api.modules.common.support.NotImplemented;
import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.schedule.dto.CreateScheduleDraftRequest;
import com.yushou.api.modules.schedule.dto.CreateScheduleRequest;
import com.yushou.api.modules.schedule.dto.FreeBusyQuery;
import com.yushou.api.modules.schedule.dto.RoomAvailabilityQuery;
import com.yushou.api.modules.schedule.dto.ScheduleListQuery;
import com.yushou.api.modules.schedule.dto.UpdateScheduleDraftRequest;
import com.yushou.api.modules.schedule.dto.UpdateScheduleRequest;
import com.yushou.api.modules.schedule.service.ScheduleService;
import com.yushou.api.modules.schedule.vo.FreeBusyVO;
import com.yushou.api.modules.schedule.vo.RoomAvailabilityVO;
import com.yushou.api.modules.schedule.vo.ScheduleDraftVO;
import com.yushou.api.modules.schedule.vo.ScheduleVO;
import com.yushou.common.api.PageResult;
import org.springframework.stereotype.Service;

/**
 * Step 1 契约骨架：ScheduleService 占位实现，所有方法明确抛出“未实现”（B0201）。
 * Step 4 将按 11.1~11.9 替换为基于 schedule_draft / schedule 表与飞书日历端口的真实实现。
 */
@Service
public class ScheduleServiceImpl implements ScheduleService {

    @Override
    public ScheduleDraftVO createDraft(CreateScheduleDraftRequest request) {
        throw NotImplemented.of("11.1 POST /api/schedule_drafts");
    }

    @Override
    public ScheduleDraftVO updateDraft(String draftId, UpdateScheduleDraftRequest request) {
        throw NotImplemented.of("11.2 PUT /api/schedule_drafts/{draftId}");
    }

    @Override
    public ConfirmationRefVO submitCreate(CreateScheduleRequest request) {
        throw NotImplemented.of("11.3 POST /api/schedules");
    }

    @Override
    public PageResult<ScheduleVO> list(ScheduleListQuery query) {
        throw NotImplemented.of("11.4 GET /api/schedules");
    }

    @Override
    public ScheduleVO detail(String scheduleId) {
        throw NotImplemented.of("11.5 GET /api/schedules/{scheduleId}");
    }

    @Override
    public ConfirmationRefVO update(String scheduleId, UpdateScheduleRequest request) {
        throw NotImplemented.of("11.6 PUT /api/schedules/{scheduleId}");
    }

    @Override
    public ConfirmationRefVO cancel(String scheduleId) {
        throw NotImplemented.of("11.7 DELETE /api/schedules/{scheduleId}");
    }

    @Override
    public FreeBusyVO freeBusy(FreeBusyQuery query) {
        throw NotImplemented.of("11.8 GET /api/free_busy");
    }

    @Override
    public RoomAvailabilityVO roomAvailability(RoomAvailabilityQuery query) {
        throw NotImplemented.of("11.9 GET /api/meeting_rooms/availability");
    }
}
