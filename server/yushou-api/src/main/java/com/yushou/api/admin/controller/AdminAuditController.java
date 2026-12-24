package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.service.AdminAuditService;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 15.7 审计查询（2 端点，只读）。 */
@RestController
@RequestMapping("/api/admin/audit_logs")
@RequiredArgsConstructor
public class AdminAuditController {

    private final AdminAuditService service;

    /** 需 admin:audit:read；时间跨度 ≤90 天，查询本身记审计。 */
    @GetMapping
    @RequirePermissions(AdminCodes.AUDIT_READ)
    public ApiResponse<PageResult<AdminDtos.AuditLogVO>> query(
            @RequestParam(value = "traceId", required = false) String traceId,
            @RequestParam(value = "taskId", required = false) String taskId,
            @RequestParam(value = "userId", required = false) String userId,
            @RequestParam(value = "action", required = false) String action,
            @RequestParam(value = "resourceType", required = false) String resourceType,
            @RequestParam(value = "result", required = false) String result,
            @RequestParam(value = "startTime", required = false) String startTime,
            @RequestParam(value = "endTime", required = false) String endTime,
            @RequestParam(value = "pageNum", required = false) Integer pageNum,
            @RequestParam(value = "pageSize", required = false) Integer pageSize,
            @RequestParam(value = "sortBy", required = false) String sortBy,
            @RequestParam(value = "sortOrder", required = false) String sortOrder) {
        PageQuery q = PageQuery.of(pageNum, pageSize);
        q.setSortBy(sortBy);
        if (sortOrder != null) {
            q.setSortOrder(sortOrder);
        }
        return ApiResponse.ok(service.query(traceId, taskId, userId, action, resourceType,
                result, startTime, endTime, q));
    }

    @GetMapping("/{auditId}")
    @RequirePermissions(AdminCodes.AUDIT_READ)
    public ApiResponse<AdminDtos.AuditLogVO> get(@PathVariable String auditId) {
        return ApiResponse.ok(service.get(auditId));
    }
}
