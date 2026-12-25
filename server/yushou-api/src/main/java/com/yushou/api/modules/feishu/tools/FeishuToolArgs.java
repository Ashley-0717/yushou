package com.yushou.api.modules.feishu.tools;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 16.2 工具适配器入参读取助手（入参已过 Schema 校验，此处只做类型/格式兜底）。 */
final class FeishuToolArgs {

    private FeishuToolArgs() {
    }

    static String string(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    static String optional(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            return new LinkedHashMap<>();
        }
        if (!(value instanceof Map<?, ?>)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "parameter " + key + " must be object");
        }
        return new LinkedHashMap<>((Map<String, Object>) value);
    }

    static List<String> strings(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof java.util.Collection<?> c)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "parameter " + key + " must be array");
        }
        List<String> result = new ArrayList<>();
        for (Object item : c) {
            result.add(String.valueOf(item));
        }
        return result;
    }

    static List<Integer> integers(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof java.util.Collection<?> c)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "parameter " + key + " must be array");
        }
        List<Integer> result = new ArrayList<>();
        for (Object item : c) {
            if (!(item instanceof Number n)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "parameter " + key + " item must be integer");
            }
            result.add(n.intValue());
        }
        return result;
    }

    static OffsetDateTime time(Map<String, Object> args, String key) {
        String raw = optional(args, key);
        if (raw == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw);
        } catch (DateTimeParseException e) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "parameter " + key + " must be ISO-8601 offset date time");
        }
    }

    static OffsetDateTime requiredTime(Map<String, Object> args, String key) {
        OffsetDateTime value = time(args, key);
        if (value == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "parameter " + key + " is required");
        }
        return value;
    }

    /** 16.2「docToken 或 docUrl / minutesToken 或 minutesUrl」二选一。 */
    static String tokenOrUrl(Map<String, Object> args, String tokenKey, String urlKey) {
        String token = optional(args, tokenKey);
        if (token != null) {
            return token;
        }
        String url = optional(args, urlKey);
        if (url == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "parameter " + tokenKey + " or " + urlKey + " is required");
        }
        int slash = url.lastIndexOf('/');
        String candidate = slash >= 0 ? url.substring(slash + 1) : url;
        int query = candidate.indexOf('?');
        if (query >= 0) {
            candidate = candidate.substring(0, query);
        }
        if (candidate.isBlank()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "unable to resolve token from " + urlKey);
        }
        return candidate;
    }

    static void requireNonBlank(String value, String key) {
        if (value == null || value.isBlank()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "parameter " + key + " is required");
        }
    }

    static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return "";
        }
        int at = email.indexOf('@');
        return at < 1 ? "***" : email.charAt(0) + "***" + email.substring(at);
    }

    static Map<String, Object> data(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}
