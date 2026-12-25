package com.yushou.api.modules.feishu.tools;

import com.yushou.api.modules.feishu.port.FeishuImPort;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/** 16.2 IM 两个写工具：feishu_im_send_card / feishu_im_send_text（idempotencyKey 透传端口）。 */
@Component
public class FeishuImToolAdapter implements FeishuToolAdapter {

    private static final String SEND_CARD = "feishu_im_send_card";
    private static final String SEND_TEXT = "feishu_im_send_text";

    private final FeishuImPort imPort;

    public FeishuImToolAdapter(FeishuImPort imPort) {
        this.imPort = imPort;
    }

    @Override
    public Set<String> names() {
        return Set.of(SEND_CARD, SEND_TEXT);
    }

    @Override
    public FeishuToolResult invoke(String toolName, Map<String, Object> arguments, FeishuToolContext context) {
        String receiveIdType = FeishuToolArgs.string(arguments, "receiveIdType");
        String receiveId = FeishuToolArgs.string(arguments, "receiveId");
        String idempotencyKey = FeishuToolArgs.string(arguments, "idempotencyKey");
        FeishuToolArgs.requireNonBlank(receiveId, "receiveId");
        FeishuToolArgs.requireNonBlank(idempotencyKey, "idempotencyKey");
        FeishuImPort.SentMessage sent = SEND_CARD.equals(toolName)
                ? imPort.sendCard(new FeishuImPort.SendCardCommand(receiveIdType, receiveId,
                        FeishuToolArgs.object(arguments, "card"), idempotencyKey))
                : imPort.sendText(new FeishuImPort.SendTextCommand(receiveIdType, receiveId,
                        FeishuToolArgs.string(arguments, "text"), idempotencyKey));
        return FeishuToolResult.ok(FeishuToolArgs.data("messageId", sent.messageId()));
    }
}
