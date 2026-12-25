package com.yushou.api.modules.schedule.vo;

import lombok.Data;

/** 建议时间：{startTime, endTime, availableCount, totalCount}（最多 3 个，无冲突时为空数组）。 */
@Data
public class ScheduleAlternativeVO {
    private String startTime = "";
    private String endTime = "";
    private Integer availableCount = 0;
    private Integer totalCount = 0;
}
