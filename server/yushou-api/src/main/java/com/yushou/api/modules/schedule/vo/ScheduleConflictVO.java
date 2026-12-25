package com.yushou.api.modules.schedule.vo;

import lombok.Data;

/**
 * 草稿冲突项：{conflictType, attendeeName?, startTime, endTime, description}。
 * conflictType ∈ ATTENDEE_BUSY / ROOM_BUSY / TIME_OVERLAP。
 */
@Data
public class ScheduleConflictVO {
    private String conflictType = "";
    /** 参会人冲突时的姓名，其他冲突为 "" */
    private String attendeeName = "";
    private String startTime = "";
    private String endTime = "";
    private String description = "";
}
