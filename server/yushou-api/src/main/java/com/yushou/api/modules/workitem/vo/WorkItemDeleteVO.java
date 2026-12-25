package com.yushou.api.modules.workitem.vo;

import lombok.Data;

/**
 * 12.8 删除待办响应：{workItemId, deleted, externalTaskRemained}。
 * 不自动删除飞书侧任务：externalTaskId 非空时 externalTaskRemained=true，前端提示需在飞书侧处理。
 */
@Data
public class WorkItemDeleteVO {
    private String workItemId = "";
    private Boolean deleted = true;
    private Boolean externalTaskRemained = false;
}
