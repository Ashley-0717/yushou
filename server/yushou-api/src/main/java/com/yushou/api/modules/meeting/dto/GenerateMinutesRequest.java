package com.yushou.api.modules.meeting.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 10.7 生成会议纪要请求体：POST /api/meetings/{meetingId}/minutes。
 */
@Data
public class GenerateMinutesRequest {

    /** 可选：覆盖会议上的纪要模板 */
    private String templateId;

    /** 可选补充要求，≤500 字 */
    @Size(max = 500)
    private String instruction;
}
