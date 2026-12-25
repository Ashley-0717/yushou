package com.yushou.api.modules.meeting.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

/**
 * Meeting.transcription 摘要：{transcriptionId, source, status, progress}。
 * 未发起转写时为空对象 {}（NON_NULL + 默认 null 字段，见接口文档 2.6）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TranscriptionBriefVO {
    private String transcriptionId;
    /** UPLOAD / FEISHU_MINUTES */
    private String source;
    /** PENDING / PROCESSING / COMPLETED / FAILED */
    private String status;
    /** 进度 0~100 */
    private Integer progress;
}
