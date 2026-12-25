package com.yushou.api.modules.workitem.vo;

import lombok.Data;

/**
 * 看板汇总：{total, dueTodayCount, overdueCount, doneThisWeekCount}。
 * 统计口径按 Asia/Shanghai 自然日计算（12.3 约定）。
 */
@Data
public class WorkItemBoardSummaryVO {
    private Integer total = 0;
    private Integer dueTodayCount = 0;
    private Integer overdueCount = 0;
    private Integer doneThisWeekCount = 0;
}
