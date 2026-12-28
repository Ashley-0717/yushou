package com.yushou.api.modules.schedule.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * Schedule 对象（11.3 确认后写入、11.4/11.5/11.6 返回）。
 * source ∈ PLATFORM/FEISHU；syncStatus ∈ PENDING_CONFIRM/SYNCED/SYNC_FAILED；status ∈ ACTIVE/CANCELLED。
 */
@Data
public class ScheduleVO {
    private String scheduleId = "";
    private String title = "";
    /** 优先级：LOW / MEDIUM / HIGH / URGENT，默认 MEDIUM */
    private String priority = "MEDIUM";
    /** 描述/备注 */
    private String description = "";
    /** 关联会议纪要 ID（仅 11.5 详情按 meeting.related_schedule_id 反查，列表/日历为空） */
    private String relatedMeetingId = "";
    private String startTime = "";
    private String endTime = "";
    private String location = "";
    private String organizerId = "";
    private String organizerName = "";
    private List<ScheduleAttendeeVO> attendees = new ArrayList<>();
    private String roomId = "";
    private String roomName = "";
    private String source = "PLATFORM";
    /** 飞书日历事件 ID，未同步时 "" */
    private String externalEventId = "";
    private String syncStatus = "PENDING_CONFIRM";
    private String status = "ACTIVE";
    private List<Integer> reminderMinutes = new ArrayList<>();
    private Integer version = 0;
    private String createdAt = "";
    private String updatedAt = "";
}
