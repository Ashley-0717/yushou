package com.yushou.common.api;

import lombok.Data;

import java.io.Serializable;
import java.util.Objects;

/**
 * 统一 API 返回体（接口设计文档 2.4）。
 * 成功：errorCode=00000；失败：A/B/C+4位，userTip 面向终端用户。
 *
 * <p>traceId 取自当前请求的 {@link TraceContext}，与响应头 X-Trace-Id 保持一致；
 * 非 Web 上下文（如内部调用、单测）下自动生成。</p>
 */
@Data
public class ApiResponse<T> implements Serializable {

    private String errorCode;
    private String errorMessage;
    private String userTip;
    private String traceId;
    private T data;

    public static <T> ApiResponse<T> ok(T data) {
        ApiResponse<T> r = new ApiResponse<>();
        r.setErrorCode(ErrorCode.SUCCESS.getCode());
        r.setErrorMessage("success");
        r.setUserTip("");
        r.setTraceId(TraceContext.currentOrNew());
        r.setData(data);
        return r;
    }

    public static <T> ApiResponse<T> ok() {
        return ok(null);
    }

    /** 失败响应：使用错误码默认 errorMessage 与 userTip。 */
    public static <T> ApiResponse<T> fail(ErrorCode errorCode) {
        return fail(errorCode, errorCode.getDefaultMessage(), errorCode.getUserTip());
    }

    /** 失败响应：自定义 errorMessage，userTip 使用错误码默认值。 */
    public static <T> ApiResponse<T> fail(ErrorCode errorCode, String errorMessage) {
        return fail(errorCode, errorMessage, errorCode.getUserTip());
    }

    /** 失败响应：自定义 errorMessage 与 userTip。 */
    public static <T> ApiResponse<T> fail(ErrorCode errorCode, String errorMessage, String userTip) {
        Objects.requireNonNull(errorCode, "errorCode");
        ApiResponse<T> r = new ApiResponse<>();
        r.setErrorCode(errorCode.getCode());
        r.setErrorMessage(errorMessage == null || errorMessage.isBlank()
                ? errorCode.getDefaultMessage() : errorMessage);
        r.setUserTip(userTip == null ? errorCode.getUserTip() : userTip);
        r.setTraceId(TraceContext.currentOrNew());
        return r;
    }

    /** 兼容旧调用：按字符串错误码构造失败响应。 */
    public static <T> ApiResponse<T> fail(String errorCode, String errorMessage, String userTip) {
        ApiResponse<T> r = new ApiResponse<>();
        r.setErrorCode(errorCode);
        r.setErrorMessage(errorMessage);
        r.setUserTip(userTip);
        r.setTraceId(TraceContext.currentOrNew());
        return r;
    }

    public static String newTraceId() {
        return TraceContext.newTraceId();
    }
}
