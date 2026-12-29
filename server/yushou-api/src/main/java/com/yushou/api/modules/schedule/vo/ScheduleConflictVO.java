package com.yushou.api.modules.schedule.vo;

import lombok.Data;

/**
 * 草稿冲突项：{conflictType, attendeeName?, startTime, endTime, description}。
 * conflictType ∈ ATTENDEE_BUSY / ROOM_BUSY / TIME_OVERLAP；
 * ATTENDEE_BUSY / TIME_OVERLAP 表示人员冲突，ROOM_BUSY 表示会议室冲突。
 */
@Data
public class ScheduleConflictVO {
    private String conflictType = "";
    /** 人员冲突时为成员姓名，ROOM_BUSY 时为会议室名称 */
    private String attendeeName = "";
    private String startTime = "";
    private String endTime = "";
    private String description = "";
}
