package com.yushou.api.modules.schedule.vo;

import lombok.Data;

/** 日程参会人：{userId, name, status}。 */
@Data
public class ScheduleAttendeeVO {
    private String userId = "";
    private String name = "";
    /** 参会状态（如 INVITED/ACCEPTED/DECLINED，由日程源返回） */
    private String status = "";
}
