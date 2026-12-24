package com.yushou.api.modules.workitem.vo;

import lombok.Data;

/** 12.9 评论列表项：{commentId, content, authorId, authorName, avatarUrl, createdAt}。 */
@Data
public class WorkItemCommentVO {
    private String commentId = "";
    private String content = "";
    private String authorId = "";
    private String authorName = "";
    private String avatarUrl = "";
    private String createdAt = "";
}
