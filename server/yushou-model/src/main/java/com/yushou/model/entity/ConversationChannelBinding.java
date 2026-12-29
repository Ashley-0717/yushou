package com.yushou.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 外部通道会话绑定（V19，C1a）：同租户×通道×用户×外部会话 → 唯一御助手会话。
 */
@Data
@TableName("conversation_channel_binding")
public class ConversationChannelBinding {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    /** 通道编码：FEISHU_IM */
    private String channel;

    private Long userId;

    /** 外部会话 ID：飞书 chat_id（oc_xxx） */
    private String externalChatId;

    /** 外部会话类型：p2p / group */
    private String chatType;

    private Long conversationId;

    private OffsetDateTime lastInboundAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;
}
