package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 eval_run 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("eval_run")
public class EvalRun {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long evalSetId;

    private String status;

    private String metrics;

    private String failedItems;

    private Long createdBy;

    private OffsetDateTime createdAt;

    private OffsetDateTime finishedAt;

}