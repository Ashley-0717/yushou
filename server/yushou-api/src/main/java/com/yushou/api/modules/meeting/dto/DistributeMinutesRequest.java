package com.yushou.api.modules.meeting.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 10.11 分发纪要请求体：POST /api/meetings/{meetingId}/distributions。
 * 提交后自动确认执行：仅为纪要待办创建任务中心待办并标记纪要已确认，不再发送飞书消息。
 */
@Data
public class DistributeMinutesRequest {

    /** 确认分发的是哪个纪要版本；与当前版本不一致返回 A0430 */
    @NotNull
    private Integer minutesVersion;

    /** 默认 true：确认后将 actionItems 创建为平台待办 */
    private Boolean createWorkItems;

    /** 附言，≤500 字 */
    @Size(max = 500)
    private String message;
}
