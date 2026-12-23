package com.yushou.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * 业务异常。携带接口设计文档 2.5 的 errorCode、HTTP 状态码与面向用户的 userTip。
 */
@Getter
public class BizException extends RuntimeException {

    private final String errorCode;
    private final String userTip;
    private final HttpStatus httpStatus;

    public BizException(String errorCode, String errorMessage, String userTip, HttpStatus httpStatus) {
        super(errorMessage);
        this.errorCode = errorCode;
        this.userTip = userTip;
        this.httpStatus = httpStatus;
    }

    /** 常用快捷构造：参数类错误 A0401 */
    public static BizException badRequest(String errorMessage) {
        return new BizException("A0401", errorMessage, "请补全必填信息后重试。", HttpStatus.BAD_REQUEST);
    }

    /** 系统内部错误 B0001 */
    public static BizException internal(String errorMessage) {
        return new BizException("B0001", errorMessage, "系统开小差了，请稍后重试。", HttpStatus.INTERNAL_SERVER_ERROR);
    }

    /** 第三方服务错误 C0001 */
    public static BizException thirdParty(String errorCode, String errorMessage) {
        return new BizException(errorCode, errorMessage, "外部服务暂时不可用，请稍后再试。", HttpStatus.BAD_GATEWAY);
    }
}
