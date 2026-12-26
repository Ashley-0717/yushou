package com.yushou.api.modules.common.support;

/**
 * 审计结果值对象：统一承载业务写操作审计的 result/detail，以及飞书回调审计的
 * success/errorCode/errorMessage，避免每个审计助手重复传 4~5 个结果参数。
 *
 * <p>约定：{@link #success(String)} 对应 result=SUCCESS 且无错误码；
 * {@link #failure(String, String, String)} 对应 result=FAILED 并携带 errorCode/errorMessage。</p>
 */
public record AuditOutcome(String result, String detail, String errorCode, String errorMessage) {

    public static final String RESULT_SUCCESS = "SUCCESS";
    public static final String RESULT_FAILED = "FAILED";

    public static AuditOutcome success(String detail) {
        return new AuditOutcome(RESULT_SUCCESS, detail == null ? "" : detail, "", "");
    }

    public static AuditOutcome failure(String detail, String errorCode, String errorMessage) {
        return new AuditOutcome(RESULT_FAILED, detail == null ? "" : detail,
                errorCode == null ? "" : errorCode, errorMessage == null ? "" : errorMessage);
    }

    public boolean success() {
        return RESULT_SUCCESS.equals(result);
    }
}
