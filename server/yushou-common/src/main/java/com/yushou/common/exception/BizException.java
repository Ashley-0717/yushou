package com.yushou.common.exception;

import com.yushou.common.api.ErrorCode;
import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * 业务异常。携带接口设计文档 2.5 的 errorCode、HTTP 状态码与面向用户的 userTip。
 *
 * <p>新代码统一使用 {@link #of(ErrorCode, String)} 或语义化工厂方法，避免手写错误码字符串。</p>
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

    public BizException(ErrorCode errorCode, String errorMessage) {
        this(errorCode, errorMessage, errorCode.getUserTip());
    }

    public BizException(ErrorCode errorCode) {
        this(errorCode, errorCode.getDefaultMessage(), errorCode.getUserTip());
    }

    public BizException(ErrorCode errorCode, String errorMessage, String userTip) {
        super(errorMessage == null || errorMessage.isBlank() ? errorCode.getDefaultMessage() : errorMessage);
        this.errorCode = errorCode.getCode();
        this.userTip = userTip == null ? errorCode.getUserTip() : userTip;
        this.httpStatus = errorCode.getHttpStatus();
    }

    /** 推荐入口：使用已登记错误码 + 面向研发的 errorMessage。 */
    public static BizException of(ErrorCode errorCode, String errorMessage) {
        return new BizException(errorCode, errorMessage);
    }

    public static BizException of(ErrorCode errorCode, String errorMessage, String userTip) {
        return new BizException(errorCode, errorMessage, userTip);
    }

    public static BizException notFound(String errorMessage) {
        return new BizException(ErrorCode.NOT_FOUND, errorMessage);
    }

    public static BizException paramMissing(String errorMessage) {
        return new BizException(ErrorCode.PARAM_MISSING, errorMessage);
    }

    public static BizException paramInvalid(String errorMessage) {
        return new BizException(ErrorCode.PARAM_INVALID, errorMessage);
    }

    public static BizException paramOutOfRange(String errorMessage) {
        return new BizException(ErrorCode.PARAM_OUT_OF_RANGE, errorMessage);
    }

    public static BizException forbidden(String errorMessage) {
        return new BizException(ErrorCode.FORBIDDEN, errorMessage);
    }

    public static BizException dataForbidden(String errorMessage) {
        return new BizException(ErrorCode.DATA_FORBIDDEN, errorMessage);
    }

    public static BizException unauthorized(String errorMessage) {
        return new BizException(ErrorCode.UNAUTHENTICATED, errorMessage);
    }

    public static BizException conflict(String errorMessage) {
        return new BizException(ErrorCode.STATE_CONFLICT, errorMessage);
    }

    public static BizException idempotencyConflict(String errorMessage) {
        return new BizException(ErrorCode.IDEMPOTENCY_CONFLICT, errorMessage);
    }

    /** 常用快捷构造：参数类错误 A0401 */
    public static BizException badRequest(String errorMessage) {
        return new BizException(ErrorCode.PARAM_MISSING, errorMessage);
    }

    /** 系统内部错误 B0001 */
    public static BizException internal(String errorMessage) {
        return new BizException(ErrorCode.INTERNAL_ERROR, errorMessage);
    }

    /** 第三方服务错误 C0001（保留自定义错误码兼容旧调用） */
    public static BizException thirdParty(String errorCode, String errorMessage) {
        return new BizException(errorCode, errorMessage, "外部服务暂时不可用，请稍后再试。", HttpStatus.BAD_GATEWAY);
    }
}
