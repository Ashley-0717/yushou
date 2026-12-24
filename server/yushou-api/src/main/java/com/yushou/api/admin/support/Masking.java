package com.yushou.api.admin.support;

import java.util.LinkedHashMap;
import java.util.Map;

/** 管理后台响应脱敏（接口文档 15.4/15.6/15.7：密钥仅掩码，永不返回明文）。 */
public final class Masking {

    private Masking() {
    }

    /** "sk-abc...3f9a" -> "sk-****3f9a"；空值返回空串。 */
    public static String secret(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String v = value.trim();
        if (v.length() <= 4) {
            return "****";
        }
        int prefix = Math.min(3, v.length() - 4);
        return v.substring(0, prefix) + "****" + v.substring(v.length() - 4);
    }

    public static String email(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        int at = value.indexOf('@');
        if (at < 1) {
            return "***";
        }
        return value.charAt(0) + "***" + value.substring(at);
    }

    public static String mobile(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String v = value.trim();
        if (v.length() < 7) {
            return "****";
        }
        return v.substring(0, 3) + "****" + v.substring(v.length() - 4);
    }

    /** 凭据 JSON 的逐字段掩码，如 {"appSecret":"****ab12"}。 */
    public static Map<String, String> credentials(Map<String, String> raw) {
        Map<String, String> masked = new LinkedHashMap<>();
        if (raw != null) {
            raw.forEach((k, v) -> masked.put(k, secret(v)));
        }
        return masked;
    }
}
