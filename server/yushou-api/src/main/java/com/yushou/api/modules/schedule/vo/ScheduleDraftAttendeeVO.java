package com.yushou.api.modules.schedule.vo;

import lombok.Data;

/** 日程草稿参会人：{userId, name, email, busyFlag, matchedFlag}。 */
@Data
public class ScheduleDraftAttendeeVO {
    private String userId = "";
    private String name = "";
    private String email = "";
    /** 检测时点是否忙碌 */
    private Boolean busyFlag = false;
    /** 是否成功匹配到平台/飞书用户 */
    private Boolean matchedFlag = false;
    /** 是否同名歧义（matchedFlag=false 且命中多个同名用户，需用户选择或移除） */
    private Boolean ambiguous = false;
}
