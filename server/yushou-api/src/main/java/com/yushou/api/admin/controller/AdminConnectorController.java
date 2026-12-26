package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.AdminConnectorService;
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

/** 15.6 连接器与工具（4 端点）。 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminConnectorController {

    private final AdminConnectorService service;
    private final ReauthGuard reauthGuard;

    @GetMapping("/connectors")
    @RequirePermissions(AdminCodes.CONNECTOR_MANAGE)
    public ApiResponse<List<AdminDtos.ConnectorVO>> connectors() {
        return ApiResponse.ok(service.list());
    }

    /** ⚠二次验证 + 幂等。 */
    @PutMapping("/connectors/{connectorId}")
    @Idempotent
    @RequirePermissions(AdminCodes.CONNECTOR_MANAGE)
    public ApiResponse<AdminDtos.ConnectorVO> updateConnector(
            @PathVariable String connectorId,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken,
            @RequestBody AdminRequests.ConnectorUpdateRequest request) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.update(connectorId, request));
    }

    /** ⚠二次验证；只读健康探测。 */
    @PostMapping("/connectors/{connectorId}/tests")
    @RequirePermissions(AdminCodes.CONNECTOR_MANAGE)
    public ApiResponse<AdminDtos.ConnectorTestResult> testConnector(
            @PathVariable String connectorId,
            @RequestHeader(value = ReauthGuard.HEADER, required = false) String reauthToken) {
        reauthGuard.require(reauthToken);
        return ApiResponse.ok(service.test(connectorId));
    }

    @GetMapping("/tools")
    @RequirePermissions(AdminCodes.CONNECTOR_MANAGE)
    public ApiResponse<List<AdminDtos.ToolVO>> tools(
            @RequestParam(value = "connectorCode", required = false) String connectorCode,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return ApiResponse.ok(service.tools(connectorCode, keyword));
    }
}
