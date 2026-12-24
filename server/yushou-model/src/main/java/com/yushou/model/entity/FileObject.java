package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import java.time.OffsetDateTime;

/**
 * 表 file_object 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("file_object")
public class FileObject {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long uploaderId;

    private String bizType;

    private String name;

    private String mimeType;

    private Long sizeBytes;

    private String sha256;

    private String bucket;

    private String objectKey;

    private String status;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}