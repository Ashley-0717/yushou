package com.yushou.api.modules.meeting.vo;

import lombok.Data;

/** 转写说话人：{speakerId, speakerName, role}。 */
@Data
public class TranscriptSpeakerVO {
    private String speakerId = "";
    private String speakerName = "";
    /** 如“主持人/参会人”，可空字符串 */
    private String role = "";
}
