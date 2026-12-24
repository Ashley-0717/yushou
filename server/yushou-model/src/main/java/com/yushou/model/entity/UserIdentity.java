package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 user_identity 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("user_identity")
public class UserIdentity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long userId;

    private String provider;

    private String openId;

    private String unionId;

    private String accessTokenCipher;

    private String refreshTokenCipher;

    private OffsetDateTime tokenExpiresAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}