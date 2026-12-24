package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import java.time.OffsetDateTime;

/**
 * 表 conversation_message 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("conversation_message")
public class ConversationMessage {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long conversationId;

    private String role;

    private String content;

    private String citations;

    private String attachments;

    private Long modelId;

    private Long promptVersionId;

    private Integer tokenIn;

    private Integer tokenOut;

    private Integer elapsedMs;

    private OffsetDateTime createdAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}