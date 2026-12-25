package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;

/** 15.7 审计查询（安全审计员/平台管理员只读；audit_log 只追加、无改删接口）。 */
public interface AdminAuditService {

    PageResult<AdminDtos.AuditLogVO> query(String traceId, String taskId, String userId,
                                           String action, String resourceType, String result,
                                           String startTime, String endTime, PageQuery query);

    AdminDtos.AuditLogVO get(String auditId);
}
