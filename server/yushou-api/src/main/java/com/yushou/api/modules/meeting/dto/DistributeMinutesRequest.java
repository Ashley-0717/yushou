package com.yushou.api.modules.meeting.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 10.11 分发纪要（两步确认）请求体：POST /api/meetings/{meetingId}/distributions。
 * 接口不直接发送，创建 MINUTES_DISTRIBUTE 确认单并返回 202。
 */
@Data
public class DistributeMinutesRequest {

    /** 确认分发的是哪个纪要版本；与当前版本不一致返回 A0430 */
    @NotNull
    private Integer minutesVersion;

    /** 站内/飞书私聊接收人（同租户用户） */
    private List<@NotBlank String> recipientUserIds;

    /** 飞书群聊 chatId；与 recipientUserIds 至少填一个（业务校验 A0401） */
    private List<@NotBlank String> recipientChatIds;

    /**
     * 分发渠道：V1.0 仅支持 ["FEISHU_IM"]。
     * 注意：渠道取值合法性在业务层校验并返回 A0403（接口文档 10.11 明确“其他渠道 A0403”，不是 A0402）。
     */
    @NotEmpty
    private List<@NotBlank String> channels;

    /** 默认 true：确认后将 actionItems 创建为平台待办 */
    private Boolean createWorkItems;

    /** 默认 false：为 true 时确认后同步创建飞书任务 */
    private Boolean syncFeishuTasks;

    /** 附言，≤500 字 */
    @Size(max = 500)
    private String message;
}
