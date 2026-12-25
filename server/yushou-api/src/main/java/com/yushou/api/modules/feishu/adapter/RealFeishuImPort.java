package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 6.1 真实飞书消息端口：对应 16.2 的 {@code feishu_im_send_card} / {@code feishu_im_send_text}。
 *
 * <p>接口映射：{@code POST /open-apis/im/v1/messages?receive_id_type={open_id|chat_id}}，
 * body 为 {@code {receive_id, msg_type, content, uuid}}：卡片 {@code msg_type=interactive}（content 为卡片 JSON 字符串），
 * 文本 {@code msg_type=text}（content 为 {@code {"text": "..."}}）。{@code idempotencyKey} 映射为飞书幂等字段
 * {@code uuid}（≤50 字符，超长时取 SHA-256 前 48 位保证确定性且不重复发送）。</p>
 */
public class RealFeishuImPort implements FeishuImPort {

    private static final Set<String> ALLOWED_RECEIVE_ID_TYPES = Set.of("open_id", "chat_id", "user_id", "email", "union_id");
    private static final int FEISHU_UUID_MAX_LENGTH = 50;

    private final FeishuOpenApiClient client;
    private final ObjectMapper objectMapper;

    public RealFeishuImPort(FeishuOpenApiClient client, ObjectMapper objectMapper) {
        this.client = client;
        this.objectMapper = objectMapper;
    }

    @Override
    public SentMessage sendCard(SendCardCommand command) {
        if (command == null) {
            throw BizException.paramMissing("command is required");
        }
        validateTarget(command.receiveIdType(), command.receiveId());
        if (command.card() == null || command.card().isEmpty()) {
            throw BizException.paramMissing("card is required");
        }
        String content = writeJson(command.card());
        return send(command.receiveIdType(), command.receiveId(), "interactive", content, command.idempotencyKey());
    }

    @Override
    public SentMessage sendText(SendTextCommand command) {
        if (command == null) {
            throw BizException.paramMissing("command is required");
        }
        validateTarget(command.receiveIdType(), command.receiveId());
        if (!StringUtils.hasText(command.text())) {
            throw BizException.paramMissing("text is required");
        }
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("text", command.text());
        return send(command.receiveIdType(), command.receiveId(), "text", writeJson(content),
                command.idempotencyKey());
    }

    private SentMessage send(String receiveIdType, String receiveId, String msgType, String content,
                             String idempotencyKey) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("receive_id", receiveId);
        body.put("msg_type", msgType);
        body.put("content", content);
        String uuid = toFeishuUuid(idempotencyKey);
        if (uuid != null) {
            body.put("uuid", uuid);
        }
        Map<String, String> query = new LinkedHashMap<>();
        query.put("receive_id_type", receiveIdType);
        JsonNode data = client.post("/open-apis/im/v1/messages", query, body).path("data");
        String messageId = data.path("message_id").asText("");
        if (!StringUtils.hasText(messageId)) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu im response missing message_id");
        }
        return new SentMessage(messageId);
    }

    private void validateTarget(String receiveIdType, String receiveId) {
        if (!StringUtils.hasText(receiveIdType) || !ALLOWED_RECEIVE_ID_TYPES.contains(receiveIdType)) {
            throw BizException.paramInvalid("receiveIdType must be one of " + ALLOWED_RECEIVE_ID_TYPES);
        }
        if (!StringUtils.hasText(receiveId)) {
            throw BizException.paramMissing("receiveId is required");
        }
    }

    /** 幂等键 → 飞书 uuid：空值不传；≤50 字符原样使用；超长取 SHA-256 前 48 位并加前缀 k。 */
    static String toFeishuUuid(String idempotencyKey) {
        if (!StringUtils.hasText(idempotencyKey)) {
            return null;
        }
        String key = idempotencyKey.trim();
        if (key.length() <= FEISHU_UUID_MAX_LENGTH) {
            return key;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return "k" + HexFormat.of().formatHex(digest).substring(0, 47);
        } catch (Exception e) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu im uuid hash failed");
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu im content serialize failed");
        }
    }
}
