package com.yushou.api.modules.common.vo;

import lombok.Data;

/** 10.4 发起转写 202 响应体：{transcriptionId, taskId, status}。 */
@Data
public class TranscriptionAcceptedVO {
    private String transcriptionId = "";
    private String taskId = "";
    /** 任务初始状态，固定 CREATED */
    private String status = "CREATED";
}
