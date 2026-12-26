package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;

/**
 * 表 role 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "role", autoResultMap = true)
public class Role {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String code;

    private String name;

    private String description;

    private Boolean systemFlag;

    private String dataScope;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String permissionCodes;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String deptIds;

    @Version
    private Integer version;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}