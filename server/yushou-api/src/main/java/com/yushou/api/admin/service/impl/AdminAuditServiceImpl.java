package com.yushou.api.admin.service.impl;

import com.yushou.api.admin.service.AdminAuditService;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.mapper.AuditLogMapper;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.admin.support.AdminAuthSupport;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.AdminIds;
import com.yushou.api.admin.support.AdminJson;
import com.yushou.api.admin.support.AdminPage;
import com.yushou.api.admin.support.AdminTime;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.AuditLog;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** 15.7 审计查询（安全审计员/平台管理员只读；audit_log 只追加、无改删接口）。 */
@Service
@RequiredArgsConstructor
public class AdminAuditServiceImpl implements AdminAuditService {

    private static final long MAX_RANGE_DAYS = 90;

    private final AuditLogMapper auditLogMapper;
    private final AdminAuditRecorder audit;

    @Override
    public PageResult<AdminDtos.AuditLogVO> query(String traceId, String taskId, String userId,
                                                   String action, String resourceType, String result,
                                                   String startTime, String endTime, PageQuery query) {
        long tenantId = AdminAuthSupport.tenantId();
        PageQuery q = query == null ? new PageQuery() : query;
        q.validate();
        String sortBy = q.requireAllowedSortBy(AdminCodes.AUDIT_SORT_FIELDS);
        boolean asc = q.isAsc();
        if (result != null && !result.isBlank() && !AdminCodes.AUDIT_RESULTS.contains(result)) {
            throw BizException.paramInvalid("invalid audit result: " + result);
        }
        OffsetDateTime start = parseTime(startTime, "startTime");
        OffsetDateTime end = parseTime(endTime, "endTime");
        if (start != null && end != null) {
            if (end.isBefore(start)) {
                throw BizException.paramInvalid("endTime must not be earlier than startTime");
            }
            if (Duration.between(start, end).toDays() > MAX_RANGE_DAYS) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                        "audit time range must be within " + MAX_RANGE_DAYS + " days");
            }
        }
        // 15.7：每次查询本身记审计
        audit.record("AUDIT_QUERY", "audit_log", null);

        List<AuditLog> rows = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getTenantId, tenantId)
                .eq(traceId != null && !traceId.isBlank(), AuditLog::getTraceId, traceId)
                .eq(taskId != null && !taskId.isBlank(), AuditLog::getTaskId,
                        taskId == null || taskId.isBlank() ? null : AdminIds.require(taskId, "taskId"))
                .eq(userId != null && !userId.isBlank(), AuditLog::getUserId,
                        userId == null || userId.isBlank() ? null : AdminIds.require(userId, "userId"))
                .eq(action != null && !action.isBlank(), AuditLog::getAction, action)
                .eq(resourceType != null && !resourceType.isBlank(), AuditLog::getResourceType, resourceType)
                .eq(result != null && !result.isBlank(), AuditLog::getResult, result)
                .ge(start != null, AuditLog::getOccurredAt, start)
                .le(end != null, AuditLog::getOccurredAt, end));
        Comparator<AuditLog> comparator = Comparator.comparing(a -> {
            OffsetDateTime t = "createdAt".equals(sortBy) ? a.getCreatedAt() : a.getOccurredAt();
            return t == null ? OffsetDateTime.MIN : t;
        });
        List<AuditLog> sorted = rows.stream().sorted(asc ? comparator : comparator.reversed()).toList();
        return AdminPage.of(sorted.stream().map(this::toVO).toList(), q);
    }

    /** 单条审计；不存在 A0420。 */
    @Override
    public AdminDtos.AuditLogVO get(String auditId) {
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(auditId, "auditId");
        AuditLog row = auditLogMapper.selectById(id);
        if (row == null || !Objects.equals(row.getTenantId(), tenantId)) {
            throw BizException.notFound("audit log not found: " + auditId);
        }
        return toVO(row);
    }

    private OffsetDateTime parseTime(String value, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim(), AdminTime.FORMATTER).atOffset(ZoneOffset.UTC);
        } catch (Exception e) {
            throw BizException.paramInvalid("invalid " + name + " (expected yyyy-MM-dd HH:mm:ss)");
        }
    }

    /** 不返回提示词原文、模型原始输出、密钥与未脱敏个人信息（接口文档 15.7）。 */
    private AdminDtos.AuditLogVO toVO(AuditLog a) {
        AdminDtos.AuditLogVO vo = new AdminDtos.AuditLogVO();
        vo.setAuditId(String.valueOf(a.getId()));
        vo.setTraceId(a.getTraceId());
        vo.setTaskId(a.getTaskId() == null ? null : String.valueOf(a.getTaskId()));
        vo.setTenantId(a.getTenantId() == null ? null : String.valueOf(a.getTenantId()));
        vo.setUserId(a.getUserId() == null ? null : String.valueOf(a.getUserId()));
        vo.setUserName(a.getUserName());
        vo.setRoleCodes(AdminJson.stringList(a.getRoleCodes()));
        vo.setActorType(a.getActorType());
        vo.setAction(a.getAction());
        vo.setResourceType(a.getResourceType());
        vo.setResourceId(a.getResourceId());
        vo.setResult(a.getResult());
        vo.setErrorCode(a.getErrorCode());
        vo.setAgentCode(a.getAgentCode());
        vo.setToolName(a.getToolName());
        vo.setParamsDigest(a.getParamsDigest());
        vo.setResultDigest(a.getResultDigest());
        vo.setConfirmUserId(a.getConfirmUserId() == null ? null : String.valueOf(a.getConfirmUserId()));
        vo.setConfirmAt(AdminTime.format(a.getConfirmAt()));
        vo.setClientIp(a.getClientIp());
        vo.setUserAgent(a.getUserAgent());
        vo.setOccurredAt(AdminTime.format(a.getOccurredAt()));
        vo.setErrorMessage(a.getErrorMessage());
        return vo;
    }
}
