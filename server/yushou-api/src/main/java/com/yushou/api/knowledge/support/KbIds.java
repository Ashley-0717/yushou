package com.yushou.api.knowledge.support;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.springframework.util.StringUtils;

/** 知识库相关的雪花 ID 字符串解析（与 KbAccessService 原静态方法保持一致）。 */
public final class KbIds {

    private KbIds() {
    }

    public static long parseId(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "invalid principal: " + field);
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "invalid principal: " + field);
        }
    }
}
