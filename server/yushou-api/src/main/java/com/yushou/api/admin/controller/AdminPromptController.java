package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.AdminPromptService;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 15.5 Prompt 管理（5 端点）。 */
@RestController
@RequestMapping("/api/admin/prompts")
@RequiredArgsConstructor
public class AdminPromptController {

    private final AdminPromptService service;
    private final ReauthGuard reauthGuard;

    @GetMapping
    @RequirePermissions(AdminCodes.PROMPT_MANAGE)
    public ApiResponse<PageResult<AdminDtos.PromptVO>> list(
            @RequestParam(value = "scene", required = false) String scene,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNum", required = false) Integer pageNum,
            @RequestParam(value = "pageSize", required = false) Integer pageSize) {
        return ApiResponse.ok(service.list(scene, keyword, PageQuery.of(pageNum, pageSize)));
    }

    @PostMapping
    @Idempotent
    @RequirePermissions(AdminCodes.PROMPT_MANAGE)
    public ApiResponse<AdminDtos.PromptVO> create(@RequestBody AdminRequests.PromptCreateRequest request) {
        return ApiResponse.ok(service.create(request));
    }

    @GetMapping("/{promptId}/versions")
    @RequirePermissions(AdminCodes.PROMPT_MANAGE)
    public ApiResponse<List<AdminDtos.PromptVersionVO>> versions(
            @PathVariable String promptId,
            @RequestParam(value = "status", required = false) String status) {
        return ApiResponse.ok(service.versions(promptId, status));
    }

    @PostMapping("/{promptId}/versions")
    @Idempotent
    @RequirePermissions(AdminCodes.PROMPT_MANAGE)
    public ApiResponse<AdminDtos.PromptVersionVO> createVersion(
            @PathVariable String promptId,
            @RequestBody AdminRequests.PromptVersionCreateRequest request) {
        return ApiResponse.ok(service.createVersion(promptId, request));
    }

    /** ⚠二次验证 + 幂等；发布门禁不满足返回 A0430。 */
    @PostMapping("/{promptId}/versions/{version}/publications")
    @Idempotent
    @RequirePermissions(AdminCodes.PROMPT_MANAGE)
    public ApiResponse<AdminDtos.PublicationResult> publish(
            @PathVariable String promptId,
            @PathVariable String version,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.PromptPublishRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.publish(promptId, version, request));
    }
}
