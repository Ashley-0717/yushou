package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import java.time.OffsetDateTime;

/**
 * 表 work_item_comment 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("work_item_comment")
public class WorkItemComment {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long workItemId;

    private Long authorId;

    private String authorName;

    private String content;

    private OffsetDateTime createdAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}