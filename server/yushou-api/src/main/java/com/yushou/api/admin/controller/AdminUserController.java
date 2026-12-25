package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.AdminUserService;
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

import java.util.List;

/** 15.2 组织、用户与权限目录（6 端点）。 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminUserController {

    private final AdminUserService service;

    /** ⚠二次验证 + 幂等；受控开通成员并绑定飞书身份（接口设计文档 V1.1 15.2）。 */
    @PostMapping("/users")
    @Idempotent
    @RequirePermissions(AdminCodes.USER_WRITE)
    public ApiResponse<AdminDtos.AdminUserVO> provision(
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.UserProvisionRequest request) {
        ReauthGuard.require(reauthToken);
        return ApiResponse.ok(service.provision(request));
    }

    @PostMapping("/organization_syncs")
    @Idempotent
    @RequirePermissions(AdminCodes.USER_WRITE)
    public ApiResponse<AdminDtos.SyncJobVO> syncOrganization(
            @RequestBody(required = false) AdminRequests.OrganizationSyncRequest request) {
        return ApiResponse.ok(service.syncOrganization(request));
    }

    @GetMapping("/departments")
    @RequirePermissions(AdminCodes.USER_READ)
    public ApiResponse<List<AdminDtos.DepartmentVO>> departments(
            @RequestParam(value = "parentId", required = false) String parentId,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return ApiResponse.ok(service.departments(parentId, keyword));
    }

    @GetMapping("/users")
    @RequirePermissions(AdminCodes.USER_READ)
    public ApiResponse<PageResult<AdminDtos.AdminUserVO>> users(
            @RequestParam(value = "deptId", required = false) String deptId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNum", required = false) Integer pageNum,
            @RequestParam(value = "pageSize", required = false) Integer pageSize) {
        return ApiResponse.ok(service.users(deptId, status, keyword, PageQuery.of(pageNum, pageSize)));
    }

    @PutMapping("/users/{userId}/status")
    @Idempotent
    @RequirePermissions(AdminCodes.USER_WRITE)
    public ApiResponse<AdminDtos.AdminUserVO> updateStatus(
            @PathVariable String userId,
            @RequestBody AdminRequests.UserStatusRequest request) {
        return ApiResponse.ok(service.updateStatus(userId, request));
    }

    /** ⚠二次验证 + 幂等。 */
    @PutMapping("/users/{userId}/roles")
    @Idempotent
    @RequirePermissions(AdminCodes.USER_WRITE)
    public ApiResponse<AdminDtos.UserRoleResult> updateRoles(
            @PathVariable String userId,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.UserRolesRequest request) {
        ReauthGuard.require(reauthToken);
        return ApiResponse.ok(service.updateRoles(userId, request));
    }

    @GetMapping("/permissions")
    @RequirePermissions(AdminCodes.USER_READ)
    public ApiResponse<List<AdminDtos.PermissionModuleVO>> permissions() {
        return ApiResponse.ok(service.permissions());
    }
}
