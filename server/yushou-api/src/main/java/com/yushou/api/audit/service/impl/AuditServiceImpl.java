package com.yushou.api.audit.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.common.api.TraceContext;
import com.yushou.mapper.AuditLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 通用审计写入（接口文档 2.13：audit_log 只追加，写入失败不阻断主流程）。
 * 支持记录成功/失败结果、关联任务、确认人以及错误码；参数只保存摘要哈希。
 */
@Service
public class AuditServiceImpl implements AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditServiceImpl.class);

    private final AuditLogMapper auditMapper;
    private final ObjectMapper objectMapper;
    private final KbAccessService kbAccess;

    public AuditServiceImpl(AuditLogMapper auditMapper, ObjectMapper objectMapper, KbAccessService kbAccess) {
        this.auditMapper = auditMapper;
        this.objectMapper = objectMapper;
        this.kbAccess = kbAccess;
    }

    @Override
    public void record(UserPrincipal user, long tenantId, long userId, String action,
                       String resourceType, String resourceId, String digestSource) {
        record(user, tenantId, userId, action, resourceType, resourceId, digestSource, (Long) null);
    }

    @Override
    public void record(UserPrincipal user, long tenantId, long userId, String action,
                       String resourceType, String resourceId, String digestSource, Long taskId) {
        write(user, tenantId, userId, action, resourceType, resourceId, "SUCCESS", "", "",
                digestSource, taskId, null, null);
    }

    @Override
    public void recordOutcome(UserPrincipal user, long tenantId, long userId, String action,
                              String resourceType, String resourceId, String digestSource,
                              boolean success, String errorCode, String errorMessage, Long taskId,
                              Long confirmUserId, OffsetDateTime confirmAt) {
        write(user, tenantId, userId, action, resourceType, resourceId,
                success ? "SUCCESS" : "FAILED",
                errorCode == null ? "" : truncate(errorCode, 16),
                errorMessage == null ? "" : truncate(errorMessage, 255),
                digestSource, taskId, confirmUserId, confirmAt);
    }

    private void write(UserPrincipal user, long tenantId, long userId, String action,
                       String resourceType, String resourceId, String result,
                       String errorCode, String errorMessage, String digestSource,
                       Long taskId, Long confirmUserId, OffsetDateTime confirmAt) {
        try {
            String traceId = TraceContext.currentOrNew();
            String digest = sha256Hex(digestSource == null ? "" : digestSource);
            auditMapper.insertOutcome(SnowflakeIdGenerator.nextId(),
                    StringUtils.hasText(traceId) && traceId.length() <= 32 ? traceId : "-",
                    tenantId, taskId, userId, kbAccess.resolveUserName(tenantId, userId),
                    objectMapper.writeValueAsString(user == null ? List.of() : user.roles()),
                    action, resourceType, resourceId, result, errorCode, errorMessage, digest,
                    confirmUserId, confirmAt, OffsetDateTime.now(ZoneOffset.UTC));
        } catch (Exception e) {
            log.warn("audit record failed, action={}, resourceId={}", action, resourceId, e);
        }
    }

    private static String sha256Hex(String value) {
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

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
