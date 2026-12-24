package com.yushou.api.conversation.dto;

import java.util.List;

/**
 * 9.5 发送消息请求体：content 1~4000 字；attachments 为 [{fileId}]（≤10 个）；knowledgeBaseIds 可选；sceneHint 默认 AUTO。
 */
public record SendMessageRequest(
        String content,
        List<AttachmentRef> attachments,
        List<String> knowledgeBaseIds,
        String sceneHint) {

    public record AttachmentRef(String fileId) {
    }
}
