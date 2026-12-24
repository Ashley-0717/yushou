package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 user_role 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("user_role")
public class UserRole {

    private Long tenantId;

    private Long userId;

    private Long roleId;

    private OffsetDateTime createdAt;

}