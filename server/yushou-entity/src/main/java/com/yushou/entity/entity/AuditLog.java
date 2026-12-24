package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 audit_log 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("audit_log")
public class AuditLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String traceId;

    private String actorType;

    private Long userId;

    private String agentCode;

    private String action;

    private String resourceType;

    private Long resourceId;

    private Long taskId;

    private String paramsDigest;

    private String resultDigest;

    private String resultCode;

    private String ip;

    private OffsetDateTime occurredAt;

}