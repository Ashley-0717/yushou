package com.yushou.api.confirmation.service;

/**
 * 确认单执行器：决策 APPROVE/MODIFY 后由后台线程执行外部写操作并回写确认单。
 * 当前已接入 DOCUMENT_DELETE（逻辑删除文档、清理切片与知识库关联并重算计数）；
 * 其余外部写类型（日程/待办/纪要分发等）待对应章节接入后在此扩展，暂以 FAILED 保留草稿。
 */
public interface ConfirmationExecutionService {

    void executeAsync(long confirmationId, long tenantId, String traceId);
}
