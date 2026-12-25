package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.modules.feishu.port.FeishuTaskPort.CreateTaskCommand;
import com.yushou.api.modules.feishu.port.FeishuTaskPort.CreatedTask;
import com.yushou.api.modules.feishu.port.FeishuTaskPort.UpdateTaskCommand;
import com.yushou.api.modules.feishu.port.FeishuTaskPort.UpdatedTask;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 6.1 任务真实适配器单测：创建（client_token/负责人/截止毫秒）、更新（update_fields 仅非空字段、状态→completed_at）。
 */
class RealFeishuTaskPortTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void createTaskPostsClientTokenOwnerAndDueInMillis() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"task\":{\"guid\":\"task_guid_1\"}}}"))) {
            RealFeishuTaskPort port = new RealFeishuTaskPort(stub.newClient());
            OffsetDateTime due = OffsetDateTime.parse("2026-12-28T18:00:00+08:00");

            CreatedTask created = port.createTask(new CreateTaskCommand("整理评审结论", "输出待办清单",
                    due, "ou_owner", "wi-123-sync"));

            assertThat(created.taskId()).isEqualTo("task_guid_1");
            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.path()).isEqualTo("/open-apis/task/v2/tasks");
            assertThat(request.query()).isEqualTo("user_id_type=open_id");
            JsonNode body = objectMapper.readTree(request.body());
            assertThat(body.path("summary").asText()).isEqualTo("整理评审结论");
            assertThat(body.path("description").asText()).isEqualTo("输出待办清单");
            assertThat(body.path("due").path("timestamp").asText())
                    .isEqualTo(String.valueOf(due.toInstant().toEpochMilli()));
            assertThat(body.path("due").path("is_all_day").asBoolean()).isFalse();
            assertThat(body.path("members").get(0).path("id").asText()).isEqualTo("ou_owner");
            assertThat(body.path("members").get(0).path("role").asText()).isEqualTo("assignee");
            assertThat(body.path("client_token").asText()).isEqualTo("wi-123-sync");
        }
    }

    @Test
    void updateTaskSendsOnlyProvidedFieldsAndMapsDoneStatusToCompletedAt() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"task\":{\"guid\":\"task_guid_1\"}}}"))) {
            RealFeishuTaskPort port = new RealFeishuTaskPort(stub.newClient());

            UpdatedTask updated = port.updateTask(new UpdateTaskCommand("task_guid_1", "新标题", null, "DONE",
                    null, null, "k"));

            assertThat(updated).isEqualTo(new UpdatedTask("task_guid_1", true));
            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.method()).isEqualTo("PATCH");
            assertThat(request.path()).isEqualTo("/open-apis/task/v2/tasks/task_guid_1");
            JsonNode body = objectMapper.readTree(request.body());
            assertThat(body.path("update_fields")).extracting(JsonNode::asText)
                    .containsExactly("summary", "completed_at");
            assertThat(body.path("task").path("completed_at").asText()).matches("\\d{13}");
            assertThat(body.path("task").has("description")).isFalse();
            assertThat(body.path("task").has("members")).isFalse();

            UpdatedTask unchanged = port.updateTask(new UpdateTaskCommand("task_guid_1", null, null, null,
                    null, null, "k"));
            assertThat(unchanged.updatedFlag()).isFalse();
        }
    }

    @Test
    void updateTaskReopenClearsCompletedAt() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"task\":{\"guid\":\"task_guid_1\"}}}"))) {
            RealFeishuTaskPort port = new RealFeishuTaskPort(stub.newClient());

            port.updateTask(new UpdateTaskCommand("task_guid_1", null, null, "OPEN", null, null, "k"));

            JsonNode body = objectMapper.readTree(stub.lastRequest().body());
            assertThat(body.path("task").path("completed_at").asText()).isEqualTo("0");
            assertThat(body.path("update_fields")).extracting(JsonNode::asText).containsExactly("completed_at");
        }
    }

    @Test
    void missingGuidAndBadInputFail() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{}}"))) {
            RealFeishuTaskPort port = new RealFeishuTaskPort(stub.newClient());

            assertThatThrownBy(() -> port.createTask(new CreateTaskCommand("x", null, null, null, null)))
                    .isInstanceOf(BizException.class)
                    .hasMessageContaining("guid");
            assertThatThrownBy(() -> port.createTask(new CreateTaskCommand(" ", null, null, null, null)))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> port.updateTask(new UpdateTaskCommand("", null, null, null, null, null, "k")))
                    .isInstanceOf(BizException.class);
        }
    }
}
