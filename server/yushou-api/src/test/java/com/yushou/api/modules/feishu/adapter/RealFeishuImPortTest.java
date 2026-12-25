package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendCardCommand;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendTextCommand;
import com.yushou.api.modules.feishu.port.FeishuImPort.SentMessage;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 6.1 消息真实适配器单测：卡片/文本请求体与 msg_type、幂等键→uuid 映射、缺 message_id 报错与参数校验。
 */
class RealFeishuImPortTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void sendCardPostsInteractiveMessageWithContentAndUuid() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"message_id\":\"om_card_1\"}}"))) {
            RealFeishuImPort port = new RealFeishuImPort(stub.newClient(), objectMapper);

            SentMessage sent = port.sendCard(new SendCardCommand("open_id", "ou_1",
                    Map.of("header", Map.of("title", Map.of("tag", "plain_text", "content", "确认卡片"))),
                    "confirm-123"));

            assertThat(sent.messageId()).isEqualTo("om_card_1");
            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.path()).isEqualTo("/open-apis/im/v1/messages");
            assertThat(request.query()).isEqualTo("receive_id_type=open_id");
            JsonNode body = objectMapper.readTree(request.body());
            assertThat(body.path("receive_id").asText()).isEqualTo("ou_1");
            assertThat(body.path("msg_type").asText()).isEqualTo("interactive");
            assertThat(body.path("uuid").asText()).isEqualTo("confirm-123");
            JsonNode content = objectMapper.readTree(body.path("content").asText());
            assertThat(content.path("header").path("title").path("content").asText()).isEqualTo("确认卡片");
        }
    }

    @Test
    void sendTextPostsTextContentAndHashesLongIdempotencyKey() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"message_id\":\"om_text_1\"}}"))) {
            RealFeishuImPort port = new RealFeishuImPort(stub.newClient(), objectMapper);
            String longKey = "1938471029384760000-workitem-sync-very-long-idempotency-key-0123456789";

            SentMessage sent = port.sendText(new SendTextCommand("chat_id", "oc_1", "纪要已生成", longKey));

            assertThat(sent.messageId()).isEqualTo("om_text_1");
            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.query()).isEqualTo("receive_id_type=chat_id");
            JsonNode body = objectMapper.readTree(request.body());
            assertThat(body.path("msg_type").asText()).isEqualTo("text");
            assertThat(objectMapper.readTree(body.path("content").asText()).path("text").asText())
                    .isEqualTo("纪要已生成");
            String uuid = body.path("uuid").asText();
            assertThat(uuid).hasSize(48).startsWith("k");
            assertThat(uuid).isEqualTo(RealFeishuImPort.toFeishuUuid(longKey));
        }
    }

    @Test
    void missingMessageIdInResponseFailsWithC0201() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{}}"))) {
            RealFeishuImPort port = new RealFeishuImPort(stub.newClient(), objectMapper);

            assertThatThrownBy(() -> port.sendText(new SendTextCommand("open_id", "ou_1", "hi", null)))
                    .isInstanceOf(BizException.class)
                    .hasMessageContaining("message_id");
        }
    }

    @Test
    void rejectsInvalidTargetOrEmptyContent() {
        RealFeishuImPort port = new RealFeishuImPort(null, objectMapper);

        assertThatThrownBy(() -> port.sendText(new SendTextCommand("group", "g_1", "hi", null)))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> port.sendText(new SendTextCommand("open_id", "", "hi", null)))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> port.sendText(new SendTextCommand("open_id", "ou_1", " ", null)))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> port.sendCard(new SendCardCommand("open_id", "ou_1", Map.of(), null)))
                .isInstanceOf(BizException.class);
    }
}
