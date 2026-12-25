package com.yushou.api.modules.feishu.port;

import java.util.Map;

/**
 * 飞书消息端口（对应 16.2 的 feishu_im_send_card / feishu_im_send_text）：
 * 10.11 分发纪要卡片/文件、确认卡片与结果通知。
 */
public interface FeishuImPort {

    /** 发送卡片；receiveIdType 取 open_id / chat_id，idempotencyKey 由调用方生成防止重复发送。 */
    SentMessage sendCard(SendCardCommand command);

    /** 发送文本消息。 */
    SentMessage sendText(SendTextCommand command);

    record SendCardCommand(String receiveIdType, String receiveId, Map<String, Object> card,
                           String idempotencyKey) {
    }

    record SendTextCommand(String receiveIdType, String receiveId, String text, String idempotencyKey) {
    }

    record SentMessage(String messageId) {
    }
}
