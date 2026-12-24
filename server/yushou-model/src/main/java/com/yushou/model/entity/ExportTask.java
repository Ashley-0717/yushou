package com.yushou.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.yushou.model.support.JsonbStringTypeHandler;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 表 export_task 对应的实体（按新 V1 基线生成）。
 * options / error 在库中为 jsonb，以 JSON 字符串承载并使用 JsonbStringTypeHandler 读写。
 */
@Data
@TableName(value = "export_task", autoResultMap = true)
public class ExportTask {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long userId;

    private String sourceType;

    private Long sourceId;

    private String format;

    private Long templateId;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String options;

    private String status;

    private Long fileId;

    private String fileName;

    private Long sizeBytes;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String error;

    private OffsetDateTime startedAt;

    private OffsetDateTime finishedAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}
