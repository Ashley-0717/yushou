package com.yushou.api.modules.feishu.tools;

import com.yushou.api.modules.feishu.port.FeishuTaskPort;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/** 16.2 任务两个写工具：feishu_task_create_task / feishu_task_update_task（client_token 由端口映射）。 */
@Component
public class FeishuTaskToolAdapter implements FeishuToolAdapter {

    private static final String CREATE_TASK = "feishu_task_create_task";
    private static final String UPDATE_TASK = "feishu_task_update_task";

    private final FeishuTaskPort taskPort;

    public FeishuTaskToolAdapter(FeishuTaskPort taskPort) {
        this.taskPort = taskPort;
    }

    @Override
    public Set<String> names() {
        return Set.of(CREATE_TASK, UPDATE_TASK);
    }

    @Override
    public FeishuToolResult invoke(String toolName, Map<String, Object> arguments, FeishuToolContext context) {
        if (CREATE_TASK.equals(toolName)) {
            FeishuTaskPort.CreatedTask created = taskPort.createTask(new FeishuTaskPort.CreateTaskCommand(
                    FeishuToolArgs.string(arguments, "summary"),
                    FeishuToolArgs.optional(arguments, "description"),
                    FeishuToolArgs.time(arguments, "dueTime"),
                    FeishuToolArgs.optional(arguments, "ownerId"),
                    FeishuToolArgs.string(arguments, "idempotencyKey")));
            return FeishuToolResult.ok(FeishuToolArgs.data("taskId", created.taskId()));
        }
        FeishuTaskPort.UpdatedTask updated = taskPort.updateTask(new FeishuTaskPort.UpdateTaskCommand(
                FeishuToolArgs.string(arguments, "taskId"),
                FeishuToolArgs.optional(arguments, "summary"),
                FeishuToolArgs.optional(arguments, "description"),
                FeishuToolArgs.optional(arguments, "status"),
                FeishuToolArgs.optional(arguments, "ownerId"),
                FeishuToolArgs.time(arguments, "dueTime"),
                FeishuToolArgs.string(arguments, "idempotencyKey")));
        return FeishuToolResult.ok(FeishuToolArgs.data("taskId", updated.taskId(),
                "updatedFlag", updated.updatedFlag()));
    }
}
