package com.yushou.api.auth.service.impl;
import com.yushou.api.auth.service.TokenService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.service.JwtService;
import com.yushou.api.auth.dto.RefreshContext;
import com.yushou.api.auth.dto.SessionSnapshot;
import com.yushou.api.auth.dto.TokenBundle;
import com.yushou.api.framework.auth.AuthProperties;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 令牌与会话存储（接口文档 2.8）：
 * accessToken 为 JWT（无状态，jti 黑名单 + sessionVersion 校验）；refreshToken 为一次性轮换的不透明串，存 Redis。
 * 键统一前缀 yushou:auth:。
 */
@Service
public class TokenServiceImpl implements TokenService {

    private static final String PREFIX = "yushou:auth:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redis;
    private final JwtService jwtService;
    private final AuthProperties props;
    private final ObjectMapper objectMapper;

    public TokenServiceImpl(StringRedisTemplate redis, JwtService jwtService,
                        AuthProperties props, ObjectMapper objectMapper) {
        this.redis = redis;
        this.jwtService = jwtService;
        this.props = props;
        this.objectMapper = objectMapper;
    }

    /** 登录：创建新会话并签发 accessToken + refreshToken */
    @Override
    public TokenBundle createSession(long userId, long tenantId, String deptId,
                                     List<String> roles, int sessionVersion) {
        String sessionId = UUID.randomUUID().toString().replace("-", "");
        long nowMillis = System.currentTimeMillis();
        Map<String, Object> session = new LinkedHashMap<>();
        session.put("userId", userId);
        session.put("tenantId", tenantId);
        session.put("sessionVersion", sessionVersion);
        session.put("loginAt", nowMillis);
        redis.opsForValue().set(sessionKey(sessionId), toJson(session), refreshTtl());
        return issueBundle(sessionId, userId, tenantId, deptId, roles, sessionVersion);
    }

    /** 刷新：在已消费的旧 refreshToken 所属会话上继续签发新令牌 */
    @Override
    public TokenBundle rotateSession(RefreshContext ctx, String deptId, List<String> roles, int sessionVersion) {
        String sessionKey = sessionKey(ctx.sessionId());
        JsonNode session = readJson(redis.opsForValue().get(sessionKey));
        if (session == null) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "session expired");
        }
        redis.expire(sessionKey, refreshTtl());
        return issueBundle(ctx.sessionId(), ctx.userId(), ctx.tenantId(), deptId, roles, sessionVersion);
    }

    /**
     * 消费 refreshToken（一次性轮换）：命中后立即删除，旧令牌作废；不存在/已用/过期抛 A0202。
     */
    @Override
    public RefreshContext consumeRefresh(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) {
            throw new BizException(ErrorCode.PARAM_MISSING, "refreshToken is required");
        }
        String hash = sha256Hex(refreshToken.trim());
        String key = refreshKey(hash);
        String value = redis.opsForValue().getAndDelete(key);
        if (value == null) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "refreshToken invalid, expired or revoked");
        }
        JsonNode node = readJson(value);
        if (node == null) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "refreshToken record corrupted");
        }
        RefreshContext ctx = new RefreshContext(
                node.path("userId").asLong(),
                node.path("tenantId").asLong(),
                node.path("sessionId").asText(""),
                node.path("sessionVersion").asInt());
        redis.opsForSet().remove(sessionRefreshKey(ctx.sessionId()), hash);
        return ctx;
    }

    /** 登出：当前 accessToken jti 加入黑名单；撤销 session 下全部 accessToken 与 refreshToken */
    @Override
    public void logout(UserPrincipal user, String refreshToken) {
        blacklist(user.jti());
        String sessionId = redis.opsForValue().get(jtiKey(user.jti()));
        if (StringUtils.hasText(refreshToken)) {
            String hash = sha256Hex(refreshToken.trim());
            JsonNode node = readJson(redis.opsForValue().get(refreshKey(hash)));
            if (node != null && node.path("userId").asLong() == parseLong(user.userId())) {
                sessionId = node.path("sessionId").asText(sessionId);
            }
        }
        if (StringUtils.hasText(sessionId)) {
            revokeSession(sessionId);
        }
    }

    @Override
    public void revokeSession(String sessionId) {
        Set<String> jtis = redis.opsForSet().members(sessionJtiKey(sessionId));
        if (jtis != null) {
            for (String jti : jtis) {
                blacklist(jti);
                redis.delete(jtiKey(jti));
            }
        }
        redis.delete(sessionJtiKey(sessionId));
        Set<String> hashes = redis.opsForSet().members(sessionRefreshKey(sessionId));
        if (hashes != null) {
            for (String hash : hashes) {
                redis.delete(refreshKey(hash));
            }
        }
        redis.delete(sessionRefreshKey(sessionId));
        redis.delete(sessionKey(sessionId));
    }

    @Override
    public boolean isBlacklisted(String jti) {
        if (!StringUtils.hasText(jti)) {
            return false;
        }
        return Boolean.TRUE.equals(redis.hasKey(blacklistKey(jti)));
    }

    /** GET /api/auth/me 的 session 字段：loginAt 取会话记录，expiresAt 取当前 accessToken exp */
    @Override
    public SessionSnapshot sessionSnapshot(String jti, int sessionVersion, long tokenExpiresAt) {
        long loginAt = 0L;
        String sessionId = redis.opsForValue().get(jtiKey(jti));
        if (StringUtils.hasText(sessionId)) {
            JsonNode session = readJson(redis.opsForValue().get(sessionKey(sessionId)));
            if (session != null) {
                loginAt = session.path("loginAt").asLong(0L);
            }
        }
        return new SessionSnapshot(loginAt, tokenExpiresAt, sessionVersion);
    }

    /** 5.5：签发一次性二次验证令牌（存哈希，5 分钟有效） */
    @Override
    public String issueReauthToken(long userId) {
        String raw = "ra_" + randomToken(24);
        redis.opsForValue().set(reauthKey(raw), String.valueOf(userId), reauthTtl());
        return raw;
    }

    /** 供后续高危管理接口校验 X-Reauth-Token：一次性消费 */
    @Override
    public boolean consumeReauthToken(long userId, String reauthToken) {
        if (!StringUtils.hasText(reauthToken)) {
            return false;
        }
        String value = redis.opsForValue().getAndDelete(reauthKey(reauthToken.trim()));
        return value != null && value.equals(String.valueOf(userId));
    }

    private TokenBundle issueBundle(String sessionId, long userId, long tenantId, String deptId,
                                    List<String> roles, int sessionVersion) {
        String jti = UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("tenantId", String.valueOf(tenantId));
        claims.put("deptId", deptId == null ? "" : deptId);
        claims.put("roles", roles == null ? List.of() : roles);
        claims.put("sessionVersion", sessionVersion);
        long ttlSeconds = props.getAccessTokenTtlSeconds();
        String accessToken = jwtService.issue(String.valueOf(userId), claims, jti, ttlSeconds);
        long expiresAt = Instant.now().getEpochSecond() + ttlSeconds;

        redis.opsForValue().set(jtiKey(jti), sessionId, accessTtl());
        redis.opsForSet().add(sessionJtiKey(sessionId), jti);
        redis.expire(sessionJtiKey(sessionId), accessTtl());

        String refreshToken = "rt_" + randomToken(32);
        String hash = sha256Hex(refreshToken);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("userId", userId);
        record.put("tenantId", tenantId);
        record.put("sessionId", sessionId);
        record.put("sessionVersion", sessionVersion);
        redis.opsForValue().set(refreshKey(hash), toJson(record), refreshTtl());
        redis.opsForSet().add(sessionRefreshKey(sessionId), hash);
        redis.expire(sessionRefreshKey(sessionId), refreshTtl());

        return new TokenBundle(accessToken, refreshToken,
                props.getAccessTokenTtlSeconds(), props.getRefreshTokenTtlSeconds(), expiresAt);
    }

    private void blacklist(String jti) {
        if (StringUtils.hasText(jti)) {
            redis.opsForValue().set(blacklistKey(jti), "1", accessTtl());
        }
    }

    private Duration accessTtl() {
        return Duration.ofSeconds(props.getAccessTokenTtlSeconds());
    }

    private Duration refreshTtl() {
        return Duration.ofSeconds(props.getRefreshTokenTtlSeconds());
    }

    private Duration reauthTtl() {
        return Duration.ofSeconds(props.getReauthTokenTtlSeconds());
    }

    private String sessionKey(String sessionId) {
        return PREFIX + "session:" + sessionId;
    }

    private String sessionJtiKey(String sessionId) {
        return PREFIX + "session:" + sessionId + ":jtis";
    }

    private String sessionRefreshKey(String sessionId) {
        return PREFIX + "session:" + sessionId + ":refresh";
    }

    private String jtiKey(String jti) {
        return PREFIX + "jti:" + jti;
    }

    private String blacklistKey(String jti) {
        return PREFIX + "blacklist:" + jti;
    }

    private String refreshKey(String hash) {
        return PREFIX + "refresh:" + hash;
    }

    private String reauthKey(String token) {
        return PREFIX + "reauth:" + sha256Hex(token);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json serialize failed", e);
        }
    }

    private JsonNode readJson(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return objectMapper.readTree(value);
        } catch (Exception e) {
            return null;
        }
    }

    private long parseLong(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (Exception e) {
            return -1L;
        }
    }

    private static String randomToken(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("sha256 failure", e);
        }
    }
}
