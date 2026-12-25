package com.yushou.api.auth.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.dto.FeishuIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 5.1 扫码认领待开通申请的 Redis 暂存（接口设计文档 V1.2 · 15.2.2）。
 *
 * <p>用 Redis Hash 暂存而非新增数据库表，保持 Flyway V1/V2/V3 零变更；
 * 不开自动建档，仅把未开通员工的真实飞书 openId 交给管理员在后台一键批准。
 * Redis 故障时只记 warn 日志，不改变 5.1 原受控白名单拒绝语义。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProvisionRequestStore {

    private static final String KEY_PREFIX = "feishu:provision:requests:";
    private static final Duration REQUEST_TTL = Duration.ofHours(24);
    private static final Duration HASH_TTL = Duration.ofDays(7);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final StringRedisTemplate redisTemplate;

    /** 待开通申请：字段与接口设计文档 15.2.2 一致。 */
    public record ProvisionRequest(
            long tenantId,
            String tenantKey,
            String openId,
            String unionId,
            String name,
            String email,
            long requestedAt,
            int requestCount) {
    }

    /** 员工扫码命中有效租户但未开通时暂存申请；重复扫码刷新时间并累加次数。 */
    public void submit(long tenantId, String tenantKey, FeishuIdentity identity) {
        try {
            String openId = identity.openId();
            String key = key(tenantId);
            HashOperations<String, String, String> hash = redisTemplate.opsForHash();
            String existing = hash.get(key, openId);
            int count = 1;
            if (existing != null && !existing.isBlank()) {
                ProvisionRequest prev = MAPPER.readValue(existing, ProvisionRequest.class);
                count = prev.requestCount() + 1;
            }
            ProvisionRequest request = new ProvisionRequest(
                    tenantId,
                    tenantKey == null ? "" : tenantKey,
                    openId,
                    identity.unionId() == null ? "" : identity.unionId(),
                    identity.name() == null ? "" : identity.name(),
                    identity.email() == null ? "" : identity.email(),
                    System.currentTimeMillis(),
                    count);
            hash.put(key, openId, MAPPER.writeValueAsString(request));
            redisTemplate.expire(key, HASH_TTL);
        } catch (Exception e) {
            log.warn("feishu provision request submit failed: tenantId={}, openId={}, err={}",
                    tenantId, identity.openId(), e.getMessage());
        }
    }

    /** 查询当前租户 24h 内有效申请，惰性清理过期项并按申请时间倒序返回。 */
    public List<ProvisionRequest> list(long tenantId) {
        try {
            String key = key(tenantId);
            HashOperations<String, String, String> hash = redisTemplate.opsForHash();
            Map<String, String> entries = hash.entries(key);
            if (entries == null || entries.isEmpty()) {
                return List.of();
            }
            long now = System.currentTimeMillis();
            long ttlMillis = REQUEST_TTL.toMillis();
            return entries.entrySet().stream()
                    .map(entry -> parse(tenantId, entry.getKey(), entry.getValue(), now, ttlMillis, hash, key))
                    .flatMap(Optional::stream)
                    .sorted(Comparator.comparingLong(ProvisionRequest::requestedAt).reversed())
                    .toList();
        } catch (Exception e) {
            log.warn("feishu provision request list failed: tenantId={}, err={}", tenantId, e.getMessage());
            return List.of();
        }
    }

    /** 按 requestId（SHA-256(openId)）在当前租户内定位申请。 */
    public Optional<ProvisionRequest> find(long tenantId, String requestId) {
        if (requestId == null || !requestId.matches("[0-9a-f]{64}")) {
            return Optional.empty();
        }
        try {
            String key = key(tenantId);
            HashOperations<String, String, String> hash = redisTemplate.opsForHash();
            Map<String, String> entries = hash.entries(key);
            if (entries == null || entries.isEmpty()) {
                return Optional.empty();
            }
            long now = System.currentTimeMillis();
            long ttlMillis = REQUEST_TTL.toMillis();
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                if (!MessageDigest.isEqual(sha256(entry.getKey()).getBytes(StandardCharsets.UTF_8),
                        requestId.getBytes(StandardCharsets.UTF_8))) {
                    continue;
                }
                return parse(tenantId, entry.getKey(), entry.getValue(), now, ttlMillis, hash, key);
            }
            return Optional.empty();
        } catch (Exception e) {
            log.warn("feishu provision request find failed: tenantId={}, err={}", tenantId, e.getMessage());
            return Optional.empty();
        }
    }

    /** 批准成功后清除申请。 */
    public void remove(long tenantId, String openId) {
        try {
            redisTemplate.opsForHash().delete(key(tenantId), openId);
        } catch (Exception e) {
            log.warn("feishu provision request remove failed: tenantId={}, err={}", tenantId, e.getMessage());
        }
    }

    /** requestId 约定：openId 的 SHA-256 十六进制摘要，避免明文 openId 在网络与界面暴露。 */
    public static String requestIdOf(String openId) {
        return sha256(openId == null ? "" : openId);
    }

    /** openId 掩码：保留前 6 位与后 4 位。 */
    public static String maskOpenId(String openId) {
        if (openId == null || openId.isBlank()) {
            return "";
        }
        String v = openId.trim();
        if (v.length() <= 10) {
            return "****";
        }
        return v.substring(0, 6) + "****" + v.substring(v.length() - 4);
    }

    private static Optional<ProvisionRequest> parse(long tenantId, String openId, String json,
                                                    long now, long ttlMillis,
                                                    HashOperations<String, String, String> hash, String key) {
        ProvisionRequest request;
        try {
            request = json == null ? null : MAPPER.readValue(json, ProvisionRequest.class);
        } catch (Exception e) {
            request = null;
        }
        if (request == null || request.openId() == null || request.openId().isBlank()
                || now - request.requestedAt() > ttlMillis || request.requestedAt() > now + 60_000L) {
            try {
                hash.delete(key, openId);
            } catch (Exception ignored) {
                // 清理失败不影响本次查询
            }
            return Optional.empty();
        }
        return Optional.of(request);
    }

    private static String key(long tenantId) {
        return KEY_PREFIX + tenantId;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }
}
