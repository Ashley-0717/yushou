package com.yushou.api.modules.schedule.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 11.3 提交创建日程请求体：POST /api/schedules。草稿必须为 READY，否则 A0430。 */
@Data
public class CreateScheduleRequest {

    /** 草稿 ID */
    @NotBlank
    private String draftId;
}
