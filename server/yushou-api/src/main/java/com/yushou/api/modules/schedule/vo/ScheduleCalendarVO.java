package com.yushou.api.modules.schedule.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 11.10 日历聚合响应：GET /api/schedules/calendar。
 *
 * <p>WEEK/MONTH 返回区间内可见日程（startTime 升序，最多 500 条）与 dailyCounts；
 * YEAR 固定 items=[]，仅返回 dailyCounts 与 12 个月键的 monthlyCounts。</p>
 */
@Data
public class ScheduleCalendarVO {
    /** WEEK / MONTH / YEAR */
    private String view = "WEEK";
    private String timeZone = "Asia/Shanghai";
    private String anchorDate = "";
    /** 周期起止（GMT，左闭右开） */
    private String rangeStart = "";
    private String rangeEnd = "";
    /** 区间内可见日程总数（items 截断前） */
    private Integer total = 0;
    private Boolean truncated = false;
    /** 仅 view=YEAR 返回：固定 "01"~"12" 12 个键 */
    private Map<String, Integer> monthlyCounts = new LinkedHashMap<>();
    /** 键为 timeZone 下自然日 yyyy-MM-dd，仅含 count > 0 的日期 */
    private Map<String, Integer> dailyCounts = new LinkedHashMap<>();
    private List<CalendarScheduleItemVO> items = new ArrayList<>();
}
