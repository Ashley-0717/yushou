package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.AdminModelService;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.ReauthGuard;
import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.common.api.ApiResponse;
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

/** 15.4 模型与路由（6 端点）。 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminModelController {

    private final AdminModelService service;
    private final ReauthGuard reauthGuard;

    @GetMapping("/models")
    @RequirePermissions(AdminCodes.MODEL_MANAGE)
    public ApiResponse<List<AdminDtos.ModelVO>> models(
            @RequestParam(value = "capability", required = false) String capability,
            @RequestParam(value = "enabled", required = false) Boolean enabled) {
        return ApiResponse.ok(service.list(capability, enabled));
    }

    /** ⚠二次验证 + 幂等；apiKey 只写不读。 */
    @PostMapping("/models")
    @Idempotent
    @RequirePermissions(AdminCodes.MODEL_MANAGE)
    public ApiResponse<AdminDtos.ModelVO> createModel(
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.ModelUpsertRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.create(request));
    }

    /** ⚠二次验证 + 幂等。 */
    @PutMapping("/models/{modelId}")
    @Idempotent
    @RequirePermissions(AdminCodes.MODEL_MANAGE)
    public ApiResponse<AdminDtos.ModelVO> updateModel(
            @PathVariable String modelId,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.ModelUpsertRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.update(modelId, request));
    }

    /** ⚠二次验证；失败时 HTTP 仍 200，success=false。 */
    @PostMapping("/models/{modelId}/tests")
    @RequirePermissions(AdminCodes.MODEL_MANAGE)
    public ApiResponse<AdminDtos.ModelTestResult> testModel(
            @PathVariable String modelId,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody(required = false) AdminRequests.ModelTestRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.test(modelId, request));
    }

    @GetMapping("/model_routes")
    @RequirePermissions(AdminCodes.MODEL_MANAGE)
    public ApiResponse<List<AdminDtos.ModelRouteVO>> routes() {
        return ApiResponse.ok(service.routes());
    }

    /** ⚠二次验证 + 幂等；预算单位分、币种固定 CNY。 */
    @PutMapping("/model_routes/{scene}")
    @Idempotent
    @RequirePermissions(AdminCodes.MODEL_MANAGE)
    public ApiResponse<AdminDtos.ModelRouteVO> updateRoute(
            @PathVariable String scene,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.ModelRouteUpdateRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.updateRoute(scene, request));
    }
}
