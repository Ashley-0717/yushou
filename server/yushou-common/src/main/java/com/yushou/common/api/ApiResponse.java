package com.yushou.common.api;

import lombok.Data;

import java.io.Serializable;
import java.util.UUID;

/**
 * 统一 API 返回体（接口设计文档 2.4）。
 * 成功：errorCode=00000；失败：A/B/C+4位，userTip 面向终端用户。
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
        r.setErrorCode("00000");
        r.setErrorMessage("success");
        r.setUserTip("");
        r.setTraceId(newTraceId());
        r.setData(data);
        return r;
    }

    public static <T> ApiResponse<T> ok() {
        return ok(null);
    }

    public static <T> ApiResponse<T> fail(String errorCode, String errorMessage, String userTip) {
        ApiResponse<T> r = new ApiResponse<>();
        r.setErrorCode(errorCode);
        r.setErrorMessage(errorMessage);
        r.setUserTip(userTip);
        r.setTraceId(newTraceId());
        return r;
    }

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
