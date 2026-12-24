package com.yushou.api.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record FeishuLoginRequest(
        @NotBlank(message = "code is required") String code,
        @NotBlank(message = "redirectUri is required") String redirectUri) {
}
