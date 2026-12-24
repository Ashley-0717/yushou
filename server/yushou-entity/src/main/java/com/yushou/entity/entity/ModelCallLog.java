package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.math.BigDecimal;

/**
 * 表 model_call_log 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("model_call_log")
public class ModelCallLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long taskId;

    private Long messageId;

    private Long modelId;

    private String capability;

    private Integer promptTokens;

    private Integer completionTokens;

    private BigDecimal costCent;

    private Integer elapsedMs;

    private OffsetDateTime createdAt;

}