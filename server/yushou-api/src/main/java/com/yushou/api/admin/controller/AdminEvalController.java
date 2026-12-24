package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.AdminEvalService;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 15.8 评测管理（4 端点）。 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminEvalController {

    private final AdminEvalService service;

    @GetMapping("/eval_sets")
    @RequirePermissions(AdminCodes.EVAL_MANAGE)
    public ApiResponse<PageResult<AdminDtos.EvalSetVO>> sets(
            @RequestParam(value = "scene", required = false) String scene,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNum", required = false) Integer pageNum,
            @RequestParam(value = "pageSize", required = false) Integer pageSize) {
        return ApiResponse.ok(service.sets(scene, keyword, PageQuery.of(pageNum, pageSize)));
    }

    @PostMapping("/eval_sets")
    @Idempotent
    @RequirePermissions(AdminCodes.EVAL_MANAGE)
    public ApiResponse<AdminDtos.EvalSetVO> createSet(@RequestBody AdminRequests.EvalSetCreateRequest request) {
        return ApiResponse.ok(service.createSet(request));
    }

    /** 创建异步评测任务：HTTP 202 + PENDING。 */
    @PostMapping("/eval_runs")
    @Idempotent
    @RequirePermissions(AdminCodes.EVAL_MANAGE)
    public ResponseEntity<ApiResponse<AdminDtos.EvalRunCreated>> createRun(
            @RequestBody AdminRequests.EvalRunCreateRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(service.createRun(request)));
    }

    @GetMapping("/eval_runs/{runId}")
    @RequirePermissions(AdminCodes.EVAL_MANAGE)
    public ApiResponse<AdminDtos.EvalRunVO> run(@PathVariable String runId) {
        return ApiResponse.ok(service.run(runId));
    }
}
