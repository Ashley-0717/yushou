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
import java.time.LocalDate;

/**
 * 表 document 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "document", autoResultMap = true)
public class Document {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long fileId;

    private String name;

    private String fileType;

    private Long sizeBytes;

    private String sensitivityLevel;

    private String parseStatus;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String parseError;

    private Long parseTaskId;

    private String parserVersion;

    private Boolean ocrUsed;

    private Integer pageCount;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String parseBlocks;

    private String parseWarnings;

    private Long parseElapsedMs;

    private OffsetDateTime parsedAt;

    private String indexStatus;

    private Integer chunkCount;

    private LocalDate effectiveDate;

    private Long ownerId;

    private String ownerName;

    @Version
    private Integer version;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}