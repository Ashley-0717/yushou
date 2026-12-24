package com.yushou.api.modules.meeting.vo;

import lombok.Data;

/**
 * 会议决议：{resolutionId, content, sourceSegmentId, pendingConfirm}。
 * 同时作为 10.9 编辑纪要 resolutions 数组元素；sourceSegmentId 用于回溯转写原文。
 */
@Data
public class MinuteResolutionVO {
    private String resolutionId = "";
    private String content = "";
    /** 来源转写片段 ID，可空字符串 */
    private String sourceSegmentId = "";
    /** 是否为待确认决议（无明确结论时为 true） */
    private Boolean pendingConfirm = false;
}
