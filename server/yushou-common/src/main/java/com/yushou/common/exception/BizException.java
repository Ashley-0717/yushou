package com.yushou.common.exception;

import lombok.Getter;

/**
 * 业务异常。携带业务错误码，禁止直接抛出 RuntimeException 给前端。
 */
@Getter
public class BizException extends RuntimeException {

    private final int code;

    public BizException(String message) {
        this(400, message);
    }

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }
}
