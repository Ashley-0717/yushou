package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 audit_log 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "audit_log", autoResultMap = true)
public class AuditLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String traceId;

    private Long tenantId;

    private Long taskId;

    private Long userId;

    private String userName;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String roleCodes;

    private String actorType;

    private String action;

    private String resourceType;

    private String resourceId;

    private String result;

    private String errorCode;

    private String errorMessage;

    private String agentCode;

    private String toolName;

    private String paramsDigest;

    private String resultDigest;

    private Long confirmUserId;

    private OffsetDateTime confirmAt;

    private String clientIp;

    private String userAgent;

    private OffsetDateTime occurredAt;

    private OffsetDateTime createdAt;

}