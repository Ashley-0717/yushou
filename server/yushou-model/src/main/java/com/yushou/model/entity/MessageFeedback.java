package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 message_feedback 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("message_feedback")
public class MessageFeedback {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long conversationId;

    private Long messageId;

    private Long userId;

    private String feedbackType;

    private String reasonCode;

    private String content;

    private String expectedAnswer;

    private OffsetDateTime createdAt;

}