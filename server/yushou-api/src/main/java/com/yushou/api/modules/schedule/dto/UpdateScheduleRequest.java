package com.yushou.api.modules.schedule.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 11.6 修改日程请求体：PUT /api/schedules/{scheduleId}。
 * 接口先重做冲突检测，再创建 CALENDAR_UPDATE 确认单返回 202，不直接修改飞书日历。
 */
@Data
public class UpdateScheduleRequest {

    @NotNull
    private Integer version;

    @Size(max = 100)
    private String title;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    @Size(max = 50)
    private List<@NotBlank String> attendeeUserIds;

    @Size(max = 200)
    private String location;

    private List<Integer> reminderMinutes;
}
