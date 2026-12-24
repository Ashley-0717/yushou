package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 model_route 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("model_route")
public class ModelRoute {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String scene;

    private Long primaryModelId;

    private Long fallbackModelId;

    private Long monthlyBudgetCent;

    private Long dailyTokenLimit;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}