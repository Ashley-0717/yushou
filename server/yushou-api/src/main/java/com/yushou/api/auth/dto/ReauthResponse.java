package com.yushou.api.auth.dto;

/**
 * 5.5 二次验证响应 data。
 */
public record ReauthResponse(String reauthToken, int expiresIn) {
}
