package com.yushou.api.admin.support;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.yushou.mapper.AuditLogMapper;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.model.entity.AuditLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;

/**
 * 管理后台写操作与审计查询自身的审计落库（接口文档 2.13 / 15.7）。
 *
 * <p>audit_log 只追加，禁止改删；审计写入失败不阻断主流程，仅记录日志。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAuditRecorder {

    private final AuditLogMapper auditLogMapper;

    public void record(String action, String resourceType, String resourceId) {
        record(action, resourceType, resourceId, null);
    }

    public void record(String action, String resourceType, String resourceId, String paramsDigest) {
        try {
            UserPrincipal principal = AuthContext.get();
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            AuditLog entry = new AuditLog();
            entry.setId(IdWorker.getId());
            entry.setTraceId(com.yushou.common.api.TraceContext.currentOrNew());
            if (principal != null) {
                entry.setTenantId(AdminAuthSupport.parseId(principal.tenantId(), "tenantId"));
                entry.setUserId(AdminAuthSupport.parseId(principal.userId(), "userId"));
                entry.setUserName(principal.name());
                entry.setRoleCodes(AdminJson.stringify(principal.roles()));
            } else {
                entry.setTenantId(0L);
            }
            entry.setActorType(principal == null ? "SERVICE" : "USER");
            entry.setAction(action);
            entry.setResourceType(resourceType);
            entry.setResourceId(resourceId);
            entry.setResult("SUCCESS");
            entry.setParamsDigest(paramsDigest == null ? digest(action + ":" + resourceId) : paramsDigest);
            entry.setOccurredAt(now);
            entry.setCreatedAt(now);
            auditLogMapper.insert(entry);
        } catch (Exception e) {
            log.warn("audit append failed: action={}, resourceType={}, resourceId={}, err={}",
                    action, resourceType, resourceId, e.getMessage());
        }
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }
}
