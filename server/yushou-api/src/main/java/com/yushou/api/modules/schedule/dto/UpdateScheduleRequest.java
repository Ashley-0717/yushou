package com.yushou.api.modules.schedule.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 11.6 修改日程请求体：PUT /api/schedules/{scheduleId}。
 * 接口先重做冲突检测，再创建 CALENDAR_UPDATE 确认单返回 202，不直接修改飞书日历。
 *
 * <p>为区分“未传”与“显式 null”，每个可编辑字段带 presence 标记：未传保持原值，
 * 显式 {@code null} 清空（title/location → ""，列表 → []；时间字段不允许清空，传 null 返回 A0402）。</p>
 */
@Data
public class UpdateScheduleRequest {

    @NotNull
    private Integer version;

    @JsonIgnore
    private boolean titleSet;
    @Size(max = 100)
    private String title;

    @JsonIgnore
    private boolean prioritySet;
    private String priority;

    @JsonIgnore
    private boolean descriptionSet;
    @Size(max = 1000)
    private String description;

    @JsonIgnore
    private boolean startTimeSet;
    private LocalDateTime startTime;

    @JsonIgnore
    private boolean endTimeSet;
    private LocalDateTime endTime;

    @JsonIgnore
    private boolean attendeeUserIdsSet;
    @Size(max = 50)
    private List<@NotBlank String> attendeeUserIds;

    @JsonIgnore
    private boolean locationSet;
    @Size(max = 200)
    private String location;

    @JsonIgnore
    private boolean reminderMinutesSet;
    private List<Integer> reminderMinutes;

    public void setTitle(String title) {
        this.title = title;
        this.titleSet = true;
    }

    public void setPriority(String priority) {
        this.priority = priority;
        this.prioritySet = true;
    }

    public void setDescription(String description) {
        this.description = description;
        this.descriptionSet = true;
    }

    public void setStartTime(LocalDateTime startTime) {
        this.startTime = startTime;
        this.startTimeSet = true;
    }

    public void setEndTime(LocalDateTime endTime) {
        this.endTime = endTime;
        this.endTimeSet = true;
    }

    public void setAttendeeUserIds(List<String> attendeeUserIds) {
        this.attendeeUserIds = attendeeUserIds;
        this.attendeeUserIdsSet = true;
    }

    public void setLocation(String location) {
        this.location = location;
        this.locationSet = true;
    }

    public void setReminderMinutes(List<Integer> reminderMinutes) {
        this.reminderMinutes = reminderMinutes;
        this.reminderMinutesSet = true;
    }
}
