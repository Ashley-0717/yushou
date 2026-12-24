package com.yushou.api.audit.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;

/**
 * 审计日志写入（audit_log 只追加；不存原文，仅存摘要/元数据）。
 */
public interface AuditRecordMapper {

    @Insert("""
            INSERT INTO audit_log
              (id, trace_id, tenant_id, user_id, user_name, role_codes, actor_type, action,
               resource_type, resource_id, result, params_digest, occurred_at, created_at)
            VALUES
              (#{id}, #{traceId}, #{tenantId}, #{userId}, #{userName}, CAST(#{roleCodes} AS jsonb),
               'USER', #{action}, #{resourceType}, #{resourceId}, 'SUCCESS', #{paramsDigest},
               #{occurredAt}, now())
            """)
    int insert(@Param("id") long id, @Param("traceId") String traceId,
               @Param("tenantId") long tenantId, @Param("userId") long userId,
               @Param("userName") String userName, @Param("roleCodes") String roleCodes,
               @Param("action") String action, @Param("resourceType") String resourceType,
               @Param("resourceId") String resourceId, @Param("paramsDigest") String paramsDigest,
               @Param("occurredAt") OffsetDateTime occurredAt);

    @Insert("""
            INSERT INTO audit_log
              (id, trace_id, tenant_id, task_id, user_id, user_name, role_codes, actor_type, action,
               resource_type, resource_id, result, error_code, error_message,
               params_digest, confirm_user_id, confirm_at, occurred_at, created_at)
            VALUES
              (#{id}, #{traceId}, #{tenantId}, #{taskId}, #{userId}, #{userName}, CAST(#{roleCodes} AS jsonb),
               'USER', #{action}, #{resourceType}, #{resourceId}, #{result}, #{errorCode}, #{errorMessage},
               #{paramsDigest}, #{confirmUserId}, #{confirmAt}, #{occurredAt}, now())
            """)
    int insertOutcome(@Param("id") long id, @Param("traceId") String traceId,
                      @Param("tenantId") long tenantId, @Param("taskId") Long taskId,
                      @Param("userId") long userId, @Param("userName") String userName,
                      @Param("roleCodes") String roleCodes, @Param("action") String action,
                      @Param("resourceType") String resourceType, @Param("resourceId") String resourceId,
                      @Param("result") String result, @Param("errorCode") String errorCode,
                      @Param("errorMessage") String errorMessage, @Param("paramsDigest") String paramsDigest,
                      @Param("confirmUserId") Long confirmUserId, @Param("confirmAt") OffsetDateTime confirmAt,
                      @Param("occurredAt") OffsetDateTime occurredAt);
}
