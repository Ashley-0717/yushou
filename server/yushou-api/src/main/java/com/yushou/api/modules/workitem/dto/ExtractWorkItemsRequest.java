package com.yushou.api.modules.workitem.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 12.4 从内容提取待办请求体：POST /api/work_item_extractions（异步 202）。
 *
 * <p>提取结果只写入任务 outputRefs.suggestedWorkItems，不直接落库；
 * sourceType=TEXT 时 text 必填 ≤5000 字，其他类型时 sourceId 必填（条件校验在业务层，缺失 A0401）。</p>
 */
@Data
public class ExtractWorkItemsRequest {

    /** TEXT / MEETING_MINUTES / DOCUMENT / CONVERSATION_MESSAGE */
    @NotBlank
    @Pattern(regexp = "TEXT|MEETING_MINUTES|DOCUMENT|CONVERSATION_MESSAGE",
            message = "sourceType must be TEXT, MEETING_MINUTES, DOCUMENT or CONVERSATION_MESSAGE")
    private String sourceType;

    /** TEXT 必填，≤5000 字 */
    @Size(max = 5000)
    private String text;

    /** 其他类型必填：meetingId / documentId / messageId（须有读权限） */
    private String sourceId;
}
