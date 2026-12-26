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
 * 表 app_user 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "app_user", autoResultMap = true)
public class AppUser {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long deptId;

    private String name;

    private String email;

    private String mobileCipher;

    private String avatarUrl;

    private String status;

    private Integer sessionVersion;

    private String language;

    private String timeZone;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String notificationChannels;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String quietHours;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String defaultTemplateIds;

    private OffsetDateTime lastLoginAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}