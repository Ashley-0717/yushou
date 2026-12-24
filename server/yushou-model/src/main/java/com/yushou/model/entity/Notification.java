package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import java.time.OffsetDateTime;

/**
 * 表 notification 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "notification", autoResultMap = true)
public class Notification {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long userId;

    private String messageType;

    private String title;

    private String content;

    private String bizType;

    private Long bizId;

    private String readStatus;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String channels;

    private OffsetDateTime readAt;

    private OffsetDateTime createdAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}