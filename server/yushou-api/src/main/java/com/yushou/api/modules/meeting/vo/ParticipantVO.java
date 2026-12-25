package com.yushou.api.modules.meeting.vo;

import lombok.Data;

/** 会议参会人（Meeting.participants 元素）。 */
@Data
public class ParticipantVO {
    private String participantId = "";
    /** 内部参会人的平台 userId；外部参会人为 "" */
    private String userId = "";
    private String name = "";
    private String email = "";
    /** INTERNAL / EXTERNAL */
    private String attendeeType = "";
}
