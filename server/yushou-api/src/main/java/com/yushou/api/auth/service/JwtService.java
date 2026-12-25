package com.yushou.api.auth.service;

import io.jsonwebtoken.Claims;

import java.util.Map;

/**
 * 平台自身 JWT（飞书登录成功后签发，后续接口鉴权用）。
 * 密钥来自环境变量 JWT_SECRET，缺省仅用于本地开发。
 */
public interface JwtService {

    String issue(String subject, Map<String, Object> claims);

    /**
     * 按指定 jti 与有效期签发令牌（第五章 2.8：accessToken 默认 2 小时，claims 含 tenantId/deptId/roles/sessionVersion）。
     */
    String issue(String subject, Map<String, Object> claims, String jti, long ttlSeconds);

    Claims parse(String token);
}
