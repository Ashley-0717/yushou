package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 organization_sync_job 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "organization_sync_job", autoResultMap = true)
public class OrganizationSyncJob {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String mode;

    private String status;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String stats;

    private String errorMessage;

    private Long createdBy;

    private OffsetDateTime startedAt;

    private OffsetDateTime finishedAt;

    private OffsetDateTime createdAt;

}