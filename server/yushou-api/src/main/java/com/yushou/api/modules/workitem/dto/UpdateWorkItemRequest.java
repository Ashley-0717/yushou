package com.yushou.api.modules.workitem.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 12.6 修改待办请求体：PUT /api/work_items/{workItemId}。
 *
 * <p>为区分“未传”与“显式 null”，每个可编辑字段带 presence 标记：未传保持原值，
 * 显式 {@code null} 清空可空字段（description → ""、ownerId → 无责任人、dueTime → 无截止时间）；
 * title / priority 不允许清空，显式 null 或空白返回 A0401/A0402。version 必填（乐观锁，冲突 A0430）。
 * 若 externalTaskId 非空，更新后 syncStatus 置 PENDING_SYNC（待 12.11 推送到飞书）。</p>
 */
@Data
public class UpdateWorkItemRequest {

    @NotNull
    private Integer version;

    @JsonIgnore
    private boolean titleSet;
    @Size(max = 120)
    private String title;

    @JsonIgnore
    private boolean descriptionSet;
    @Size(max = 2000)
    private String description;

    @JsonIgnore
    private boolean ownerIdSet;
    private String ownerId;

    @JsonIgnore
    private boolean dueTimeSet;
    private LocalDateTime dueTime;

    @JsonIgnore
    private boolean prioritySet;
    @Pattern(regexp = "LOW|MEDIUM|HIGH|URGENT", message = "priority must be LOW, MEDIUM, HIGH or URGENT")
    private String priority;

    public void setTitle(String title) {
        this.title = title;
        this.titleSet = true;
    }

    public void setDescription(String description) {
        this.description = description;
        this.descriptionSet = true;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
        this.ownerIdSet = true;
    }

    public void setDueTime(LocalDateTime dueTime) {
        this.dueTime = dueTime;
        this.dueTimeSet = true;
    }

    public void setPriority(String priority) {
        this.priority = priority;
        this.prioritySet = true;
    }
}
