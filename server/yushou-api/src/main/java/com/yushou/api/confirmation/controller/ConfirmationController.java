package com.yushou.api.confirmation.controller;

import com.yushou.common.api.PageResult;
import com.yushou.common.api.ApiResponse;
import com.yushou.api.confirmation.dto.ConfirmationSummaryView;
import com.yushou.api.confirmation.dto.ConfirmationView;
import com.yushou.api.confirmation.dto.DecisionRequest;
import com.yushou.api.confirmation.service.ConfirmationService;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 第十三章 13.9 待确认列表、13.10 确认单详情、13.11 提交确认决策。
 */
@RestController
@RequestMapping("/api/confirmations")
public class ConfirmationController {

    private final ConfirmationService confirmationService;

    public ConfirmationController(ConfirmationService confirmationService) {
        this.confirmationService = confirmationService;
    }

    /** 13.9 待确认列表 GET /api/confirmations */
    @GetMapping
    public ApiResponse<PageResult<ConfirmationSummaryView>> list(
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) String confirmationType,
            @RequestParam(required = false) String assigneeScope,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder) {
        return ApiResponse.ok(confirmationService.list(status, confirmationType, assigneeScope,
                pageNum, pageSize, sortBy, sortOrder));
    }

    /** 13.10 确认单详情 GET /api/confirmations/{confirmationId} */
    @GetMapping("/{confirmationId}")
    public ApiResponse<ConfirmationView> detail(@PathVariable String confirmationId) {
        return ApiResponse.ok(confirmationService.detail(confirmationId));
    }

    /** 13.11 提交确认决策 POST /api/confirmations/{confirmationId}/decisions */
    @Idempotent
    @PostMapping("/{confirmationId}/decisions")
    public ApiResponse<ConfirmationView> decide(@PathVariable String confirmationId,
                                           @RequestBody(required = false) DecisionRequest request) {
        return ApiResponse.ok(confirmationService.decide(confirmationId, request));
    }
}
