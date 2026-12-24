package com.yushou.api.modules.workitem.vo;

import lombok.Data;

/** 12.10 添加评论响应：{commentId, workItemId, content, authorId, authorName, createdAt}。 */
@Data
public class WorkItemCommentCreatedVO {
    private String commentId = "";
    private String workItemId = "";
    private String content = "";
    private String authorId = "";
    private String authorName = "";
    private String createdAt = "";
}
