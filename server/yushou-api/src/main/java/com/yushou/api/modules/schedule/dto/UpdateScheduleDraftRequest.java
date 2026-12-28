package com.yushou.api.modules.schedule.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 11.2 修改日程草稿请求体：PUT /api/schedule_drafts/{draftId}。
 * 结构化字段均可选（未传不修改），version 必填（乐观锁，冲突 A0430）；更新后重跑冲突检测与候选时间。
 *
 * <p>为区分“未传”与“显式 null”，每个可编辑字段带一个 presence 标记：
 * Jackson 仅在 JSON 中出现该字段时调用 setter（缺省不调用），因此 setter 中置标记即可。
 * 显式传 {@code null} 表示清空（title/location/roomId → ""，时间 → null，列表 → []）。</p>
 */
@Data
public class UpdateScheduleDraftRequest {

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
    private boolean roomIdSet;
    private String roomId;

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

    public void setRoomId(String roomId) {
        this.roomId = roomId;
        this.roomIdSet = true;
    }

    public void setReminderMinutes(List<Integer> reminderMinutes) {
        this.reminderMinutes = reminderMinutes;
        this.reminderMinutesSet = true;
    }
}
