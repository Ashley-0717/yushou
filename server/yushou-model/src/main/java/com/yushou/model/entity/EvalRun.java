package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.math.BigDecimal;

/**
 * 表 eval_run 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "eval_run", autoResultMap = true)
public class EvalRun {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long evalSetId;

    private String status;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String target;

    private Integer total;

    private Integer passed;

    private BigDecimal passRate;

    private Boolean passedFlag;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String metrics;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String failureSamples;

    private String note;

    private Long createdBy;

    private OffsetDateTime startedAt;

    private OffsetDateTime finishedAt;

    private OffsetDateTime createdAt;

}