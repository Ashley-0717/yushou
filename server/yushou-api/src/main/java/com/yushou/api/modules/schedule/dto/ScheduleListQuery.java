package com.yushou.api.modules.schedule.dto;

import com.yushou.common.api.PageQuery;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 11.4 查询日程参数：GET /api/schedules。
 * startTime/endTime 必填，跨度 ≤62 天（业务校验）；sortBy 白名单仅 startTime。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ScheduleListQuery extends PageQuery {

    /** 查询范围起点（GMT，必填） */
    @NotNull
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTime;

    /** 查询范围终点（GMT，必填，跨度 ≤62 天） */
    @NotNull
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
}
