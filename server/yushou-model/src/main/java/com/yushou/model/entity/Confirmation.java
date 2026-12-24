package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;

/**
 * 表 confirmation 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "confirmation", autoResultMap = true)
public class Confirmation {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String confirmationType;

    private Long taskId;

    private Long stepId;

    private Long requestedBy;

    private String title;

    private String summary;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String payload;

    private String riskLevel;

    private String status;

    @Version
    private Integer version;

    private OffsetDateTime expiresAt;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String decision;

    private String executionResult;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}