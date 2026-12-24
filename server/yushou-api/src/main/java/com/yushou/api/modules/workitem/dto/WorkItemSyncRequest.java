package com.yushou.api.modules.workitem.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 12.11 提交待办同步请求体：POST /api/work_item_syncs。
 * 不直接调用飞书，创建 WORK_ITEM_SYNC 确认单（1~50 个待办，均须当前用户有权处理）。
 */
@Data
public class WorkItemSyncRequest {

    @NotEmpty
    @Size(max = 50)
    private List<@NotBlank String> workItemIds;

    /** 同步目标：V1.0 仅 FEISHU_TASK */
    @NotBlank
    @Pattern(regexp = "FEISHU_TASK", message = "target must be FEISHU_TASK")
    private String target;
}
