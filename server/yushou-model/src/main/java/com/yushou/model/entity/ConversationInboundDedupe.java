package com.yushou.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 外部通道入站消息去重（V19，C1a）：同租户×通道×外部消息 ID 只处理一次。
 */
@Data
@TableName("conversation_inbound_dedupe")
public class ConversationInboundDedupe {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String channel;

    /** 飞书 message_id（om_xxx） */
    private String externalMessageId;

    /** 该消息落入的会话 ID（审计用，0 表示未知） */
    private Long conversationId;

    private OffsetDateTime createdAt;
}
