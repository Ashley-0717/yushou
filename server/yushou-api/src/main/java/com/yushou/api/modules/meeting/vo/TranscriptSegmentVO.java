package com.yushou.api.modules.meeting.vo;

import lombok.Data;

/**
 * 转写片段：{segmentId, seq, startMs, endMs, speakerId, speakerName, text, confidence}。
 * confidence 按接口文档 2.7 以 DecimalString（0.0000~1.0000）返回。
 */
@Data
public class TranscriptSegmentVO {
    private String segmentId = "";
    private Integer seq = 0;
    private Long startMs = 0L;
    private Long endMs = 0L;
    private String speakerId = "";
    private String speakerName = "";
    private String text = "";
    /** 置信度字符串，如 "0.9500"；无则 "" */
    private String confidence = "";
}
