package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.service.AdminMetricsService;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 15.9 运营概览（1 端点）。 */
@RestController
@RequestMapping("/api/admin/metrics")
@RequiredArgsConstructor
public class AdminMetricsController {

    private final AdminMetricsService service;

    /** 需 admin:metrics:read；period=7d|30d（默认 7d），时间范围按 GMT 返回。 */
    @GetMapping("/overview")
    @RequirePermissions(AdminCodes.METRICS_READ)
    public ApiResponse<AdminDtos.MetricsOverviewVO> overview(
            @RequestParam(value = "period", required = false) String period,
            @RequestParam(value = "deptId", required = false) String deptId) {
        return ApiResponse.ok(service.overview(period, deptId));
    }
}
