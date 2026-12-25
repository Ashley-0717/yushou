package com.yushou.api.document.service;

import com.yushou.api.document.dto.ComparisonRequest;
import com.yushou.api.document.dto.DraftRequest;
import com.yushou.api.document.dto.SummaryRequest;
import com.yushou.api.document.dto.TaskAcceptedResponse;

/**
 * 第八章文档 AI 任务：8.6 生成摘要、8.7 多文档比对、8.8 生成文档初稿。
 * 接口只创建 task（HTTP 202 {taskId, status=CREATED}），实际生成在后台线程池执行并把结果写入
 * task.output_refs（摘要/比对/草稿文档/导出单），任务事件写入 task_event，供任务中心与 SSE 使用。
 * 当前为本地抽取式实现（不调用外部大模型），输入不足时明确提示而不会编造内容。
 */
public interface DocumentTaskService {

    // ================================================================== 8.6 生成文档摘要

    TaskAcceptedResponse summarize(String documentIdRaw, SummaryRequest request);

    // ================================================================== 8.7 多文档比对

    TaskAcceptedResponse compare(ComparisonRequest request);

    // ================================================================== 8.8 生成文档初稿

    TaskAcceptedResponse draft(DraftRequest request);
}
