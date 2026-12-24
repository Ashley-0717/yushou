package com.yushou.api.modules.workitem.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 12.6 修改待办请求体：PUT /api/work_items/{workItemId}。
 * 未传字段不修改；显式 null 清空可空字段（dueTime/description 等）；version 必填（乐观锁，冲突 A0430）。
 * 若 externalTaskId 非空，更新后 syncStatus 置 PENDING_SYNC（待 12.11 推送到飞书）。
 */
@Data
public class UpdateWorkItemRequest {

    @NotNull
    private Integer version;

    @Size(max = 120)
    private String title;

    @Size(max = 2000)
    private String description;

    private String ownerId;

    private LocalDateTime dueTime;

    @Pattern(regexp = "LOW|MEDIUM|HIGH|URGENT", message = "priority must be LOW, MEDIUM, HIGH or URGENT")
    private String priority;
}
