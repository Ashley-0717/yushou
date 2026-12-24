package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 idempotency_record 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("idempotency_record")
public class IdempotencyRecord {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String method;

    private String path;

    private String idempotencyKey;

    private String requestHash;

    private String status;

    private Integer responseCode;

    private String responseBody;

    private OffsetDateTime createdAt;

    private OffsetDateTime expiresAt;

}