package com.yushou.common.api;

import org.springframework.http.HttpStatus;

/**
 * 接口错误码总表（接口设计文档 2.5）。
 *
 * <p>规则：5 位字符串，A=用户端错误、B=当前系统错误、C=第三方服务错误；成功固定为 00000。
 * 新增错误码必须先登记到接口文档并评审，编号永久固定、不复用。</p>
 *
 * <p>错误码只用于程序判断、日志与监控，不得直接展示给用户；面向用户的文案统一取 {@link #getUserTip()}。</p>
 */
public enum ErrorCode {

    SUCCESS("00000", HttpStatus.OK, "success", ""),

    // ===== A：用户端错误 =====
    UNAUTHENTICATED("A0201", HttpStatus.UNAUTHORIZED, "unauthenticated: access token missing or expired", "登录已过期，请重新登录。"),
    INVALID_TOKEN("A0202", HttpStatus.UNAUTHORIZED, "invalid token", "登录状态无效，请重新登录。"),
    FEISHU_AUTH_FAILED("A0210", HttpStatus.BAD_REQUEST, "feishu authorization code invalid or expired", "飞书授权失败，请重新发起授权。"),
    SESSION_EXPIRED("A0230", HttpStatus.UNAUTHORIZED, "session expired", "当前会话已失效，请重新登录。"),

    FORBIDDEN("A0301", HttpStatus.FORBIDDEN, "permission denied", "你的账号没有该功能的使用权限。"),
    DATA_FORBIDDEN("A0302", HttpStatus.FORBIDDEN, "data permission denied", "你没有该内容的访问权限，请联系负责人开通。"),
    CROSS_TENANT("A0303", HttpStatus.FORBIDDEN, "cross-tenant access denied", "无权访问该资源，请确认账号与租户是否正确。"),
    REAUTH_REQUIRED("A0340", HttpStatus.FORBIDDEN, "reauth required", "该操作需要重新验证身份，请完成验证后再试。"),

    PARAM_MISSING("A0401", HttpStatus.BAD_REQUEST, "required parameter missing", "请补全必填信息后重试。"),
    PARAM_INVALID("A0402", HttpStatus.BAD_REQUEST, "invalid parameter format or type", "提交的内容格式不正确，请检查后重试。"),
    PARAM_OUT_OF_RANGE("A0403", HttpStatus.BAD_REQUEST, "parameter out of allowed range", "参数超出允许范围。"),
    PAYLOAD_TOO_LARGE("A0404", HttpStatus.PAYLOAD_TOO_LARGE, "request body or file too large", "文件过大，单个文件不能超过 200MB。"),
    UNSUPPORTED_MEDIA("A0410", HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported file or media type", "暂不支持该文件格式，请上传 Word、PDF、PPT、Excel 或图片。"),
    FILE_REJECTED("A0421", HttpStatus.BAD_REQUEST, "file rejected by security scan", "文件未通过安全检测，请更换文件后重试。"),
    NOT_FOUND("A0420", HttpStatus.NOT_FOUND, "resource not found", "你要找的内容不存在或已被删除。"),
    IDEMPOTENCY_CONFLICT("A0429", HttpStatus.CONFLICT, "idempotency key conflict or request in progress", "请勿重复提交。"),
    STATE_CONFLICT("A0430", HttpStatus.CONFLICT, "state conflict or optimistic lock mismatch", "当前状态已变化，请刷新后重试。"),
    QUOTA_EXCEEDED("A0450", HttpStatus.TOO_MANY_REQUESTS, "tenant quota exceeded", "当前资源额度已用完，请联系管理员。"),
    RATE_LIMITED("A0501", HttpStatus.TOO_MANY_REQUESTS, "rate limit exceeded", "操作太频繁，请稍后再试。"),
    CONCURRENCY_LIMITED("A0502", HttpStatus.TOO_MANY_REQUESTS, "concurrent task limit exceeded", "当前任务较多，请稍后再试或等待已有任务完成。"),

    // ===== B：当前系统执行错误 =====
    INTERNAL_ERROR("B0001", HttpStatus.INTERNAL_SERVER_ERROR, "internal server error", "系统开小差了，请稍后重试；如持续失败请联系管理员并提供追踪号。"),
    TIMEOUT("B0100", HttpStatus.GATEWAY_TIMEOUT, "execution timeout", "处理超时，请稍后重试或联系管理员。"),
    DEGRADED("B0201", HttpStatus.SERVICE_UNAVAILABLE, "service degraded", "当前部分功能暂时受限，其他功能仍可使用。"),
    SYSTEM_PROTECTED("B0210", HttpStatus.SERVICE_UNAVAILABLE, "system protective throttling", "系统繁忙，请稍后再试。"),
    STORAGE_FAILED("B0321", HttpStatus.INTERNAL_SERVER_ERROR, "file storage failure", "文件处理失败，请重新上传。"),

    // ===== C：第三方服务错误 =====
    THIRD_PARTY_ERROR("C0001", HttpStatus.BAD_GATEWAY, "third-party service error", "外部服务暂时不可用，请稍后再试。"),
    MODEL_UNAVAILABLE("C0101", HttpStatus.SERVICE_UNAVAILABLE, "model service unavailable or circuit open", "模型服务繁忙，已为你保留内容，请稍后重试。"),
    MODEL_ABNORMAL("C0102", HttpStatus.BAD_GATEWAY, "model returned abnormal or empty content", "生成结果异常，请重试。"),
    FEISHU_API_ERROR("C0201", HttpStatus.BAD_GATEWAY, "feishu api error", "飞书暂时无法访问，已保存草稿，请稍后重试。"),
    FEISHU_RATE_LIMITED("C0202", HttpStatus.TOO_MANY_REQUESTS, "feishu api rate limited", "飞书请求过于频繁，请稍后再试。"),
    ASR_FAILED("C0301", HttpStatus.BAD_GATEWAY, "speech transcription failed", "语音转写未完成，录音已保存，请稍后重试或上传文字稿。"),
    OCR_FAILED("C0302", HttpStatus.BAD_GATEWAY, "ocr failed or low confidence", "图片识别未完全成功，请核对标出的页面。"),
    CONTENT_SAFETY_ERROR("C0401", HttpStatus.BAD_GATEWAY, "content safety service error", "内容安全检查暂时无法完成，请稍后重试。");

    private final String code;
    private final HttpStatus httpStatus;
    private final String defaultMessage;
    private final String userTip;

    ErrorCode(String code, HttpStatus httpStatus, String defaultMessage, String userTip) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
        this.userTip = userTip;
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }

    public String getUserTip() {
        return userTip;
    }

    public boolean isSuccess() {
        return this == SUCCESS;
    }

    /** 按 5 位错误码反查枚举；未登记返回 null。 */
    public static ErrorCode fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (ErrorCode value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return null;
    }
}
