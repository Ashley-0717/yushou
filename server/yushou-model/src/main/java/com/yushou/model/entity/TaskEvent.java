package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 task_event 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("task_event")
public class TaskEvent {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long taskId;

    private String eventType;

    private String payload;

    private OffsetDateTime createdAt;

}