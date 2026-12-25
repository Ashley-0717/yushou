package com.yushou.api.audit.service;

import com.yushou.api.framework.auth.UserPrincipal;

import java.time.OffsetDateTime;

/**
 * 通用审计写入（接口文档 2.13：audit_log 只追加，写入失败不阻断主流程）。
 * 支持记录成功/失败结果、关联任务、确认人以及错误码；参数只保存摘要哈希。
 */
public interface AuditService {

    void record(UserPrincipal user, long tenantId, long userId, String action,
                String resourceType, String resourceId, String digestSource);

    void record(UserPrincipal user, long tenantId, long userId, String action,
                String resourceType, String resourceId, String digestSource, Long taskId);

    void recordOutcome(UserPrincipal user, long tenantId, long userId, String action,
                       String resourceType, String resourceId, String digestSource,
                       boolean success, String errorCode, String errorMessage, Long taskId,
                       Long confirmUserId, OffsetDateTime confirmAt);
}
