package com.yushou.api.auth.service.impl;

import com.yushou.api.auth.service.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Map;

/**
 * 平台自身 JWT（飞书登录成功后签发，后续接口鉴权用）。
 * 密钥来自环境变量 JWT_SECRET，缺省仅用于本地开发。
 */
@Service
public class JwtServiceImpl implements JwtService {

    private final SecretKey key;
    private final long expireHours;

    public JwtServiceImpl(@Value("${JWT_SECRET:dev-only-secret-change-me-0123456789abcdef}") String secret,
                      @Value("${JWT_EXPIRE_HOURS:72}") long expireHours) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            byte[] padded = new byte[32];
            System.arraycopy(bytes, 0, padded, 0, bytes.length);
            bytes = padded;
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.expireHours = expireHours;
    }

    @Override
    public String issue(String subject, Map<String, Object> claims) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(subject)
                .claims(claims)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(expireHours, ChronoUnit.HOURS)))
                .signWith(key)
                .compact();
    }

    /**
     * 按指定 jti 与有效期签发令牌（第五章 2.8：accessToken 默认 2 小时，claims 含 tenantId/deptId/roles/sessionVersion）。
     */
    @Override
    public String issue(String subject, Map<String, Object> claims, String jti, long ttlSeconds) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(subject)
                .id(jti)
                .claims(claims)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(ttlSeconds)))
                .signWith(key)
                .compact();
    }

    @Override
    public Claims parse(String token) {
        return Jwts.parser().verifyWith(key).build()
                .parseSignedClaims(token).getPayload();
    }
}
