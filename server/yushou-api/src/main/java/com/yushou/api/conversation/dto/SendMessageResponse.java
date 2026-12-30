package com.yushou.api.conversation.dto;

import java.util.List;

/**
 * 9.5 发送消息响应（HTTP 202）：用户消息与助手消息共享同一 taskId。
 *
 * <p>A1 总调度接线：意图判定把握不足时返回 status=NEED_CLARIFICATION，
 * 三个消息/任务 ID 均为空（不建任务、不写消息），由 needClarify / clarifyQuestion /
 * candidates 给出提示与候选场景，前端选中后带 sceneHint 重发。
 */
public record SendMessageResponse(
        String userMessageId,
        String assistantMessageId,
        String taskId,
        String status,
        boolean needClarify,
        String clarifyQuestion,
        List<String> candidates) {

    /** 常规路径：已创建任务与消息 */
    public SendMessageResponse(String userMessageId, String assistantMessageId, String taskId, String status) {
        this(userMessageId, assistantMessageId, taskId, status, false, "", List.of());
    }

    /** 澄清路径：不落库 */
    public static SendMessageResponse clarification(String question, List<String> candidates) {
        return new SendMessageResponse("", "", "", "NEED_CLARIFICATION", true,
                question == null ? "" : question, candidates == null ? List.of() : List.copyOf(candidates));
    }
}
