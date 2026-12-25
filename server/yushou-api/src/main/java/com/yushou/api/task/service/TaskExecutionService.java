package com.yushou.api.task.service;

import com.yushou.model.entity.Task;
import com.yushou.model.entity.TaskStep;

import java.util.List;
import java.util.Map;

/**
 * 任务与事件流统一写入（第十三章任务中心的前置实现）：
 *  - 创建任务/步骤、维护状态机（CREATED→PLANNING→RUNNING→SUCCEEDED/FAILED）；
 *  - 每个状态变化写入 task_event，事件类型与载荷字段严格对齐接口文档 2.10（SSE 协议），
 *    后续 13.6 SSE 与 13.3 任务详情可直接读取 task / task_step / task_event；
 *  - 事件载荷只含摘要与引用，不写模型原文/敏感内容。
 */
public interface TaskExecutionService {

    long createTask(long tenantId, long userId, String scene, String title,
                    Long conversationId, Long sourceMessageId,
                    Map<String, Object> input, List<String> agentCodes);

    long createTask(long taskId, long tenantId, long userId, String scene, String title,
                    Long conversationId, Long sourceMessageId,
                    Map<String, Object> input, List<String> agentCodes);

    void markPlanning(long taskId, long tenantId, int progress);

    void markRunning(long taskId, long tenantId, int progress, String currentStepCode);

    void transitionTo(long taskId, long tenantId, String status, int progress, String currentStepCode);

    long addStep(long tenantId, long taskId, int seq, String stepCode, String stepName,
                 String agentCode, String inputSummary);

    void startStep(long tenantId, long taskId, long stepId, String stepCode, String agentCode);

    void completeStep(long tenantId, long taskId, long stepId, String stepCode,
                      String agentCode, String outputSummary);

    void failStep(long tenantId, long taskId, long stepId, String stepCode, String agentCode,
                  String outputSummary, String errorCode, String errorMessage);

    void completeTask(long taskId, long tenantId, String resultSummary, Map<String, Object> outputRefs);

    void failTask(long taskId, long tenantId, String errorCode, String errorMessage,
                  String userTip, boolean retryable);

    long appendEvent(long tenantId, long taskId, String eventType, Map<String, Object> data);

    Task findTask(long taskId, long tenantId);

    List<TaskStep> findSteps(long taskId, long tenantId);
}
