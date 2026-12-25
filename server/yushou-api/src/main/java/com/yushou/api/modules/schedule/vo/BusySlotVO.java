package com.yushou.api.modules.schedule.vo;

import lombok.Data;

/** 占用时段：{startTime, endTime}（只给时段，不含标题/参会人）。 */
@Data
public class BusySlotVO {
    private String startTime = "";
    private String endTime = "";
}
