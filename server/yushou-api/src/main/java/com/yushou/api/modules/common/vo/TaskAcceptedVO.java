package com.yushou.api.modules.common.vo;

import lombok.Data;

/** 异步任务已受理的统一 202 响应体（10.7 生成纪要、12.4 提取待办）：{taskId, status}。 */
@Data
public class TaskAcceptedVO {
    private String taskId = "";
    /** 任务初始状态，固定 CREATED */
    private String status = "CREATED";
}
