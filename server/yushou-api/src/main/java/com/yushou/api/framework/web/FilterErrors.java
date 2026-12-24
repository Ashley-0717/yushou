package com.yushou.api.framework.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.ErrorCode;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * Filter 层直接输出统一响应体（Filter 抛出的异常不进 @RestControllerAdvice）。
 */
public final class FilterErrors {

    private FilterErrors() {
    }

    public static void write(ObjectMapper objectMapper, HttpServletResponse response,
                             ErrorCode errorCode, String errorMessage) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(errorCode.getHttpStatus().value());
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), ApiResponse.fail(errorCode, errorMessage));
    }

    /** 按已登记的 5 位错误码字符串 + 自定义 userTip 输出（如会话失效 A0230 携带业务提示）。 */
    public static void write(ObjectMapper objectMapper, HttpServletResponse response,
                             String errorCode, String errorMessage, String userTip) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        ErrorCode resolved = ErrorCode.fromCode(errorCode);
        response.setStatus(resolved == null ? 400 : resolved.getHttpStatus().value());
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), ApiResponse.fail(errorCode, errorMessage, userTip));
    }
}
