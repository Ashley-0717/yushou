package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;

/**
 * 表 confirmation 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("confirmation")
public class Confirmation {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long taskId;

    private String confirmationType;

    private String title;

    private String payload;

    private String status;

    private String decision;

    private String executionResult;

    private OffsetDateTime expiryDt;

    private OffsetDateTime expiresAt;

    private Long createdBy;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @Version
    private Integer version;

}