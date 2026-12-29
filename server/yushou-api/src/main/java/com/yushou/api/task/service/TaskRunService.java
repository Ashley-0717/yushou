package com.yushou.api.task.service;

import com.yushou.api.framework.auth.UserPrincipal;

/**
 * 13.1 手工创建任务的执行器（异步）：按场景调用大模型 / 知识库检索 / 任务场景处理器，
 * 并将过程写入 task_step 与 task_event（task.status / step.status / task.completed / task.failed /
 * confirmation.required）。支持在暂停、取消、接管时中断正在执行的线程。
 */
public interface TaskRunService {

    void submit(long taskId, long tenantId, long userId, UserPrincipal actor, String scene, String traceId);

    boolean isActive(long taskId);

    /** 中断正在执行的任务线程（暂停/取消/人工接管时调用），由执行线程协作退出并清理步骤 */
    void interrupt(long taskId);
}
