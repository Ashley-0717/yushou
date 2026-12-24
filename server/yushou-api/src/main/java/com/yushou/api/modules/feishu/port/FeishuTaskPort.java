package com.yushou.api.modules.feishu.port;

import java.time.OffsetDateTime;

/**
 * 飞书任务端口（对应 16.2 的 feishu_task_create_task / feishu_task_update_task）：
 * 12.11 待办同步与 10.11 纪要分发（syncFeishuTasks=true）确认后的执行器调用。
 */
public interface FeishuTaskPort {

    /** 创建飞书任务；idempotencyKey（client_token）由调用方按 workItemId + 目标字段哈希生成。 */
    CreatedTask createTask(CreateTaskCommand command);

    /** 更新飞书任务（标题/描述/状态/责任人/截止时间，按需传值）。 */
    UpdatedTask updateTask(UpdateTaskCommand command);

    record CreateTaskCommand(String summary, String description, OffsetDateTime dueTime,
                             String ownerId, String idempotencyKey) {
    }

    record CreatedTask(String taskId) {
    }

    record UpdateTaskCommand(String taskId, String summary, String description, String status,
                             String ownerId, OffsetDateTime dueTime, String idempotencyKey) {
    }

    record UpdatedTask(String taskId, boolean updatedFlag) {
    }
}
