package com.yushou.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 export_task 对应的实体（按新 V1 基线生成）。
 */
@TableName("export_task")
public class ExportTask {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long userId;

    private String sourceType;

    private Long sourceId;

    private String format;

    private Long templateId;

    private String options;

    private String status;

    private Long fileId;

    private String fileName;

    private Long sizeBytes;

    private String error;

    private OffsetDateTime startedAt;

    private OffsetDateTime finishedAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}