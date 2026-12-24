package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 webhook_event 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("webhook_event")
public class WebhookEvent {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String eventId;

    private Long tenantId;

    private String eventType;

    private String payload;

    private String status;

    private Integer retryCount;

    private String errorMessage;

    private OffsetDateTime receivedAt;

    private OffsetDateTime processedAt;

}