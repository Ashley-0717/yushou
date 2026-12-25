package com.yushou.api.modules.workitem.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 12.2 创建待办请求体：POST /api/work_items。
 * 创建后固定 status=TODO、syncStatus=NOT_SYNCED、sourceType=MANUAL。
 */
@Data
public class CreateWorkItemRequest {

    /** 标题，1~120 字 */
    @NotBlank
    @Size(max = 120)
    private String title;

    /** 描述，≤2000 字 */
    @Size(max = 2000)
    private String description;

    /** 责任人 userId；不传默认当前用户，指派他人须同租户且符合权限规则（业务校验） */
    private String ownerId;

    /** 截止时间（GMT）；可空，显式 null 表示无截止时间 */
    private LocalDateTime dueTime;

    /** 优先级，默认 MEDIUM；LOW/MEDIUM/HIGH/URGENT */
    @Pattern(regexp = "LOW|MEDIUM|HIGH|URGENT", message = "priority must be LOW, MEDIUM, HIGH or URGENT")
    private String priority;
}
