package com.yushou.api.auth.dto;

/**
 * 飞书 OAuth 登录后拿到的用户身份（只保留平台需要的字段）。
 */
public record FeishuIdentity(
        String openId,
        String unionId,
        String name,
        String avatarUrl,
        String email,
        String tenantKey) {
}
