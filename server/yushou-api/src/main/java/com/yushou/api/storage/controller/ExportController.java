package com.yushou.api.storage.controller;

import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.api.storage.dto.ExportCreateRequest;
import com.yushou.api.storage.dto.ExportCreateResponse;
import com.yushou.api.storage.dto.ExportTaskResponse;
import com.yushou.api.storage.service.ExportService;
import com.yushou.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 导出接口（接口设计文档 14.4~14.5）。
 */
@RestController
@RequestMapping("/api/exports")
@RequiredArgsConstructor
public class ExportController {

    private final ExportService exportService;

    /** 14.4 创建导出任务：HTTP 202 + PENDING。 */
    @PostMapping
    @Idempotent
    public ResponseEntity<ApiResponse<ExportCreateResponse>> create(@RequestBody ExportCreateRequest request) {
        ExportCreateResponse data = exportService.create(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }

    /** 14.5 查询导出任务。 */
    @GetMapping("/{exportId}")
    public ApiResponse<ExportTaskResponse> get(@PathVariable Long exportId) {
        return ApiResponse.ok(exportService.get(exportId));
    }
}
