package com.yushou.api.auth.controller;

import com.yushou.api.auth.dto.PreferencesResponse;
import com.yushou.api.auth.dto.UpdatePreferencesRequest;
import com.yushou.api.auth.service.PreferenceService;
import com.yushou.common.api.ApiResponse;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 第五章 5.6 / 5.7 个人偏好（PUT 写接口需 Idempotency-Key，由 @Idempotent 切面校验）。
 */
@RestController
@RequestMapping("/api/users/me/preferences")
public class UserPreferenceController {

    private final PreferenceService preferenceService;

    public UserPreferenceController(PreferenceService preferenceService) {
        this.preferenceService = preferenceService;
    }

    /** 5.6 查询个人偏好 */
    @GetMapping
    public ApiResponse<PreferencesResponse> get() {
        return ApiResponse.ok(preferenceService.get());
    }

    /** 5.7 更新个人偏好 */
    @Idempotent
    @PutMapping
    public ApiResponse<PreferencesResponse> update(@RequestBody UpdatePreferencesRequest request) {
        return ApiResponse.ok(preferenceService.update(request));
    }
}
