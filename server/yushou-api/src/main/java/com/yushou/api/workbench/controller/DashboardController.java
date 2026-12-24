package com.yushou.api.workbench.controller;

import com.yushou.common.api.ApiResponse;
import com.yushou.api.workbench.dto.OverviewResponse;
import com.yushou.api.workbench.dto.SceneEntry;
import com.yushou.api.workbench.service.DashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 第六章 工作台：6.1 概览、6.2 场景入口。
 */
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /** 6.1 工作台概览 GET /api/dashboard/overview?date=yyyy-MM-dd */
    @GetMapping("/overview")
    public ApiResponse<OverviewResponse> overview(@RequestParam(required = false) String date) {
        return ApiResponse.ok(dashboardService.overview(date));
    }

    /** 6.2 场景入口与模板推荐 GET /api/dashboard/scenes?deptId=&role= */
    @GetMapping("/scenes")
    public ApiResponse<List<SceneEntry>> scenes(@RequestParam(required = false) String deptId,
                                           @RequestParam(required = false) String role) {
        return ApiResponse.ok(dashboardService.scenes(deptId, role));
    }
}
