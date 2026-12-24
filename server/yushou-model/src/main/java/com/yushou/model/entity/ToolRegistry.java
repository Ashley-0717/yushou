package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 tool_registry 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "tool_registry", autoResultMap = true)
public class ToolRegistry {

    @TableId(type = IdType.ASSIGN_ID)
    private String toolName;

    private String displayName;

    private String description;

    private String connectorCode;

    private String riskLevel;

    private Boolean requiresConfirmation;

    private Boolean enabled;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String inputSchema;

    private OffsetDateTime updatedAt;

}