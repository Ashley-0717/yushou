package com.yushou.api.modules.schedule.vo;

import lombok.Data;

/**
 * 11.10 日历聚合接口的轻量日程项（不含 attendees 明细，仅 attendeeCount）。
 */
@Data
public class CalendarScheduleItemVO {
    private String scheduleId = "";
    private String title = "";
    private String startTime = "";
    private String endTime = "";
    /** LOW / MEDIUM / HIGH / URGENT */
    private String priority = "MEDIUM";
    /** ACTIVE / CANCELLED */
    private String status = "ACTIVE";
    private String organizerName = "";
    private String location = "";
    private String roomName = "";
    /** PLATFORM / FEISHU */
    private String source = "PLATFORM";
    /** PENDING_CONFIRM / SYNCED / SYNC_FAILED */
    private String syncStatus = "";
    private Integer attendeeCount = 0;
    /** 当前用户作为参会人的回复状态：INVITED（待确认）/ ACCEPTED / DECLINED；非参会人为空 */
    private String inviteStatus = "";
    /** 尚未回复（未确认）的受邀人数：不含已接受/已拒绝 */
    private Integer unconfirmedCount = 0;
}
