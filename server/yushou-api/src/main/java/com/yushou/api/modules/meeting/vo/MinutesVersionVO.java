package com.yushou.api.modules.meeting.vo;

import lombok.Data;

/** 10.10 纪要版本记录列表项：{version, summary, changeType, createdBy, createdByName, createdAt}。 */
@Data
public class MinutesVersionVO {
    private Integer version = 0;
    private String summary = "";
    /** AI_GENERATED / MANUAL_EDIT */
    private String changeType = "";
    private String createdBy = "";
    private String createdByName = "";
    private String createdAt = "";
}
