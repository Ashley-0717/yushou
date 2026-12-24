package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 data_retention_policy 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("data_retention_policy")
public class DataRetentionPolicy {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String bizType;

    private Integer retentionDays;

    private String action;

    private Boolean enabled;

    private Long updatedBy;

    private OffsetDateTime updatedAt;

}