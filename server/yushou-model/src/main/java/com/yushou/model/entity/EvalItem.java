package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 eval_item 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "eval_item", autoResultMap = true)
public class EvalItem {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long evalSetId;

    private Integer seq;

    private String input;

    private String expectedOutput;

    private String criteria;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String kbIds;

    private OffsetDateTime createdAt;

}