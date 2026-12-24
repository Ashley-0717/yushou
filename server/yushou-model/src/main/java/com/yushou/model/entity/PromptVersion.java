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
 * 表 prompt_version 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "prompt_version", autoResultMap = true)
public class PromptVersion {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long promptId;

    @Version
    private Integer version;

    private String content;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String variables;

    private String status;

    private String changelog;

    private Long createdBy;

    private String createdByName;

    private OffsetDateTime createdAt;

    private OffsetDateTime publishedAt;

    private Long publishedBy;

    private String publishedByName;

}