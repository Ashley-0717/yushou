package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.modules.feishu.port.FeishuTaskPort;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 6.1 真实飞书任务端口：对应 16.2 的 {@code feishu_task_create_task} / {@code feishu_task_update_task}，
 * 供 12.11 待办同步与 10.11 纪要分发（syncFeishuTasks=true）确认后的执行器调用。
 *
 * <p>接口映射（飞书开放平台 task v2，tenant_access_token）：</p>
 * <ul>
 *   <li>创建：{@code POST /open-apis/task/v2/tasks?user_id_type=open_id}，body
 *       {@code {summary, description?, due?{timestamp(毫秒), is_all_day}, members?[{id,type:user,role:assignee}], client_token?}}
 *       → {@code data.task.guid}；{@code idempotencyKey} 映射为 {@code client_token}（飞书侧幂等）；</li>
 *   <li>更新：{@code PATCH /open-apis/task/v2/tasks/{taskId}?user_id_type=open_id}，body
 *       {@code {update_fields:[...], task:{...}}}，仅提交调用方传入的非空字段（飞书不支持在 update_fields 中更新
 *       members，传入 ownerId 时另行调用 {@code POST .../tasks/{taskId}/add_members} 添加负责人，接口幂等）；
 *       状态为 DONE/COMPLETED/已完成 时写 {@code completed_at=当前毫秒}，回到未完成时写 {@code "0"}。</li>
 * </ul>
 */
public class RealFeishuTaskPort implements FeishuTaskPort {

    private static final Set<String> DONE_STATUSES = Set.of("DONE", "COMPLETED", "FINISHED", "已完成", "完成");
    private static final Set<String> OPEN_STATUSES = Set.of("OPEN", "TODO", "PENDING", "IN_PROGRESS", "未完成", "进行中");
    private static final int CLIENT_TOKEN_MAX_LENGTH = 64;

    private final FeishuOpenApiClient client;

    public RealFeishuTaskPort(FeishuOpenApiClient client) {
        this.client = client;
    }

    @Override
    public CreatedTask createTask(CreateTaskCommand command) {
        if (command == null || !StringUtils.hasText(command.summary())) {
            throw BizException.paramMissing("summary is required");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("summary", command.summary());
        if (StringUtils.hasText(command.description())) {
            body.put("description", command.description());
        }
        if (command.dueTime() != null) {
            body.put("due", due(command.dueTime()));
        }
        if (StringUtils.hasText(command.ownerId())) {
            body.put("members", List.of(member(command.ownerId())));
        }
        String clientToken = clientToken(command.idempotencyKey());
        if (clientToken != null) {
            body.put("client_token", clientToken);
        }
        JsonNode data = client.post("/open-apis/task/v2/tasks", Map.of("user_id_type", "open_id"), body)
                .path("data");
        String taskId = data.path("task").path("guid").asText("");
        if (!StringUtils.hasText(taskId)) {
            taskId = data.path("guid").asText("");
        }
        if (!StringUtils.hasText(taskId)) {
            taskId = data.path("task_id").asText("");
        }
        if (!StringUtils.hasText(taskId)) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu task response missing task guid");
        }
        return new CreatedTask(taskId);
    }

    @Override
    public UpdatedTask updateTask(UpdateTaskCommand command) {
        if (command == null || !StringUtils.hasText(command.taskId())) {
            throw BizException.paramMissing("taskId is required");
        }
        List<String> updateFields = new ArrayList<>();
        Map<String, Object> task = new LinkedHashMap<>();
        if (StringUtils.hasText(command.summary())) {
            updateFields.add("summary");
            task.put("summary", command.summary());
        }
        if (StringUtils.hasText(command.description())) {
            updateFields.add("description");
            task.put("description", command.description());
        }
        if (command.dueTime() != null) {
            updateFields.add("due");
            task.put("due", due(command.dueTime()));
        }
        if (StringUtils.hasText(command.status())) {
            String status = command.status().trim().toUpperCase(Locale.ROOT);
            if (DONE_STATUSES.contains(status) || DONE_STATUSES.contains(command.status().trim())) {
                updateFields.add("completed_at");
                task.put("completed_at", String.valueOf(System.currentTimeMillis()));
            } else if (OPEN_STATUSES.contains(status) || OPEN_STATUSES.contains(command.status().trim())) {
                updateFields.add("completed_at");
                task.put("completed_at", "0");
            }
        }
        String resultId = command.taskId();
        boolean updated = false;
        if (!updateFields.isEmpty()) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("update_fields", updateFields);
            body.put("task", task);
            JsonNode data = client.patch("/open-apis/task/v2/tasks/" + command.taskId(),
                    Map.of("user_id_type", "open_id"), body).path("data");
            String guid = data.path("task").path("guid").asText("");
            if (StringUtils.hasText(guid)) {
                resultId = guid;
            }
            updated = true;
        }
        // 飞书 task v2 PATCH 的 update_fields 不支持 members（1470400），负责人变更单独调用 add_members（幂等）
        if (StringUtils.hasText(command.ownerId())) {
            client.post("/open-apis/task/v2/tasks/" + command.taskId() + "/add_members",
                    Map.of("user_id_type", "open_id"),
                    Map.of("members", List.of(member(command.ownerId()))));
            updated = true;
        }
        return new UpdatedTask(resultId, updated);
    }

    private Map<String, Object> due(OffsetDateTime dueTime) {
        Map<String, Object> due = new LinkedHashMap<>();
        // 飞书任务 v2 due.timestamp 为毫秒时间戳字符串
        due.put("timestamp", String.valueOf(dueTime.toInstant().toEpochMilli()));
        due.put("is_all_day", false);
        return due;
    }

    private Map<String, Object> member(String ownerId) {
        Map<String, Object> member = new LinkedHashMap<>();
        member.put("id", ownerId);
        member.put("type", "user");
        member.put("role", "assignee");
        return member;
    }

    /** client_token 最长 64 字符；超长时取 SHA-256 十六进制前 64 位。 */
    static String clientToken(String idempotencyKey) {
        if (!StringUtils.hasText(idempotencyKey)) {
            return null;
        }
        String key = idempotencyKey.trim();
        if (key.length() <= CLIENT_TOKEN_MAX_LENGTH) {
            return key;
        }
        return RealFeishuImPort.toFeishuUuid(key + "-task");
    }
}
