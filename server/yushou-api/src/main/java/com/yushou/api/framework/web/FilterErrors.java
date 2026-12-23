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
}
