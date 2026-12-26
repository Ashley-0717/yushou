package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.AdminTenantService;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.ReauthGuard;
import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 15.1 租户管理（3 端点）。 */
@RestController
@RequestMapping("/api/admin/tenants")
@RequiredArgsConstructor
public class AdminTenantController {

    private final AdminTenantService service;
    private final ReauthGuard reauthGuard;

    @GetMapping
    @RequirePermissions(AdminCodes.TENANT_READ)
    public ApiResponse<PageResult<AdminDtos.TenantVO>> list(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNum", required = false) Integer pageNum,
            @RequestParam(value = "pageSize", required = false) Integer pageSize) {
        return ApiResponse.ok(service.list(status, keyword, PageQuery.of(pageNum, pageSize)));
    }

    /** ⚠二次验证 + 幂等。 */
    @PostMapping
    @Idempotent
    @RequirePermissions(AdminCodes.TENANT_WRITE)
    public ApiResponse<AdminDtos.TenantVO> create(
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.TenantCreateRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.create(request));
    }

    /** ⚠二次验证 + 幂等；SUSPENDED 后登录/接口由认证章节按 A0230 拦截。 */
    @PutMapping("/{tenantId}")
    @Idempotent
    @RequirePermissions(AdminCodes.TENANT_WRITE)
    public ApiResponse<AdminDtos.TenantVO> update(
            @PathVariable String tenantId,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.TenantUpdateRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.update(tenantId, request));
    }
}
