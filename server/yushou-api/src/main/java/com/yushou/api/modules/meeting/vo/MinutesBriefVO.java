package com.yushou.api.modules.meeting.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

/**
 * Meeting.minutes 摘要：{minutesId, status, version}。
 * 未生成纪要时为空对象 {}（NON_NULL + 默认 null 字段）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class MinutesBriefVO {
    private String minutesId;
    /** GENERATING / DRAFT / CONFIRMED */
    private String status;
    private Integer version;
    /** 生成进度 0~100（GENERATING 状态有效） */
    private Integer progress;
}
