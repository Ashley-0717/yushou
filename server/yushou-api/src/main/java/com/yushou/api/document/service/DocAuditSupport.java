package com.yushou.api.document.service;

import com.yushou.common.api.TraceContext;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.audit.mapper.AuditRecordMapper;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.util.SnowflakeIdGenerator;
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
 * 第八章文档相关审计记录（audit_log 只追加；写入失败不阻断主流程）。
 */
@Service
public class DocAuditSupport {

    private static final Logger log = LoggerFactory.getLogger(DocAuditSupport.class);

    private final AuditRecordMapper auditMapper;
    private final ObjectMapper objectMapper;
    private final KbAccessService kbAccess;

    public DocAuditSupport(AuditRecordMapper auditMapper, ObjectMapper objectMapper, KbAccessService kbAccess) {
        this.auditMapper = auditMapper;
        this.objectMapper = objectMapper;
        this.kbAccess = kbAccess;
    }

    public void record(UserPrincipal user, long tenantId, long userId, String action,
                       String resourceType, String resourceId, String digestSource) {
        try {
            String traceId = TraceContext.currentOrNew();
            String digest = sha256Hex(digestSource == null ? "" : digestSource);
            auditMapper.insert(SnowflakeIdGenerator.nextId(),
                    StringUtils.hasText(traceId) && traceId.length() <= 32 ? traceId : "-",
                    tenantId, userId, kbAccess.resolveUserName(tenantId, userId),
                    objectMapper.writeValueAsString(user == null ? List.of() : user.roles()),
                    action, resourceType, resourceId, digest, OffsetDateTime.now(ZoneOffset.UTC));
        } catch (Exception e) {
            log.warn("audit record failed, action={}, resourceId={}", action, resourceId, e);
        }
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
