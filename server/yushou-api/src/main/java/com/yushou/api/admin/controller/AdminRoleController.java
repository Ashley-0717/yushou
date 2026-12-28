package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.AdminRoleService;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.ReauthGuard;
import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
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
import java.util.Map;

/** 15.3 角色管理（4 端点）。 */
@RestController
@RequestMapping("/api/admin/roles")
@RequiredArgsConstructor
public class AdminRoleController {

    private final AdminRoleService service;
    private final ReauthGuard reauthGuard;

    /** 权限在 Service 内校验：admin:role:manage / admin:user:read / admin:user:write 任一即可（用户管理页需要角色目录）。 */
    @GetMapping
    public ApiResponse<List<AdminDtos.RoleVO>> list(
            @RequestParam(value = "keyword", required = false) String keyword) {
        return ApiResponse.ok(service.list(keyword));
    }

    /** ⚠二次验证 + 幂等。 */
    @PostMapping
    @Idempotent
    @RequirePermissions(AdminCodes.ROLE_MANAGE)
    public ApiResponse<AdminDtos.RoleVO> create(
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.RoleUpsertRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.create(request));
    }

    /** ⚠二次验证 + 幂等。 */
    @PutMapping("/{roleId}")
    @Idempotent
    @RequirePermissions(AdminCodes.ROLE_MANAGE)
    public ApiResponse<AdminDtos.RoleVO> update(
            @PathVariable String roleId,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.RoleUpsertRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.update(roleId, request));
    }

    /** ⚠二次验证 + 幂等；响应 data: {}。 */
    @DeleteMapping("/{roleId}")
    @Idempotent
    @RequirePermissions(AdminCodes.ROLE_MANAGE)
    public ApiResponse<Map<String, Object>> delete(
            @PathVariable String roleId,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken) {
        reauthGuard.require(reauthToken);
        service.delete(roleId);
        return ApiResponse.ok(Map.of());
    }
}
