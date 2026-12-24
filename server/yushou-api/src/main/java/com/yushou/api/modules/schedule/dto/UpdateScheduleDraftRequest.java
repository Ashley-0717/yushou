package com.yushou.api.modules.schedule.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 11.2 修改日程草稿请求体：PUT /api/schedule_drafts/{draftId}。
 * 结构化字段均可选（未传不修改），version 必填（乐观锁，冲突 A0430）；更新后重跑冲突检测与候选时间。
 */
@Data
public class UpdateScheduleDraftRequest {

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

    private String roomId;

    private List<Integer> reminderMinutes;
}
