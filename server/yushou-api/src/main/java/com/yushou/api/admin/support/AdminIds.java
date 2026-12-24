package com.yushou.api.admin.support;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;

/** 路径/请求体中的雪花 ID 字符串解析（接口文档 2.7：ID 一律按 String 传输）。 */
public final class AdminIds {

    private AdminIds() {
    }

    public static long require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw BizException.of(ErrorCode.PARAM_MISSING, name + " is required");
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "invalid " + name + ": " + value);
        }
    }
}
