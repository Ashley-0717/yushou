package com.yushou.api.modules.workitem.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 12.7 变更待办状态请求体：PUT /api/work_items/{workItemId}/status。
 *
 * <p>允许流转：TODO→DOING/DONE/CANCELLED、DOING→TODO/DONE/CANCELLED、DONE→TODO、CANCELLED→TODO；
 * 非法流转返回 A0430（业务校验）。</p>
 */
@Data
public class UpdateWorkItemStatusRequest {

    @NotBlank
    @Pattern(regexp = "TODO|DOING|DONE|CANCELLED", message = "status must be TODO, DOING, DONE or CANCELLED")
    private String status;

    @NotNull
    private Integer version;

    /** 可选说明，≤500 字；非空时按 12.10 语义写入评论（由业务实现决定） */
    @Size(max = 500)
    private String comment;
}
