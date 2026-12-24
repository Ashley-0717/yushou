package com.yushou.api.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record ReauthRequest(@NotBlank(message = "code is required") String code) {
}
