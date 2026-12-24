package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 idempotency_record 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "idempotency_record", autoResultMap = true)
public class IdempotencyRecord {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long userId;

    private String method;

    private String path;

    private String idempotencyKey;

    private String requestHash;

    private String status;

    private Integer responseCode;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String responseBody;

    private OffsetDateTime expiresAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}