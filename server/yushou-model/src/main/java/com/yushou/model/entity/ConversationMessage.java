package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 conversation_message 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "conversation_message", autoResultMap = true)
public class ConversationMessage {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long conversationId;

    private Long userId;

    private String role;

    private String status;

    private String content;

    private Long taskId;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String citations;

    private String attachments;

    private Long feedbackId;

    private String finishReason;

    private String error;

    private Long elapsedMs;

    private String modelName;

    private Integer promptTokens;

    private Integer completionTokens;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}