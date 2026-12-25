package com.yushou.api.task.service;

import com.yushou.api.framework.auth.UserPrincipal;

/**
 * 13.1 手工创建任务的本地执行器（异步）。
 * 当前不接外部大模型/飞书：根据场景执行本地检索/文档摘录/场景引导，
 * 并将过程写入 task_step 与 task_event（task.status / step.status / task.completed / task.failed）。
 */
public interface TaskRunService {

    void submit(long taskId, long tenantId, long userId, UserPrincipal actor, String scene, String traceId);

    boolean isActive(long taskId);
}
