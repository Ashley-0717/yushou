package com.yushou.api.modules.workitem.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 12.10 添加评论请求体：POST /api/work_items/{workItemId}/comments。 */
@Data
public class AddCommentRequest {

    /** 评论内容，1~1000 字 */
    @NotBlank
    @Size(max = 1000)
    private String content;
}
