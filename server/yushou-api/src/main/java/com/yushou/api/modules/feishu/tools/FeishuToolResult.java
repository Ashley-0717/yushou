package com.yushou.api.modules.feishu.tools;

import java.util.Map;

/**
 * 16.2 工具统一返回 {@code {success, data, errorCode, errorMessage}}。
 *
 * <p>errorCode 取 {@link com.yushou.common.api.ErrorCode} 已登记编码；失败时 data 为空 Map，
 * errorMessage 为面向研发的摘要（不含令牌/凭据/明文入参）。</p>
 */
public record FeishuToolResult(boolean success, Map<String, Object> data,
                               String errorCode, String errorMessage) {

    public static FeishuToolResult ok(Map<String, Object> data) {
        return new FeishuToolResult(true, data == null ? Map.of() : data, "", "");
    }

    public static FeishuToolResult fail(String errorCode, String errorMessage) {
        return new FeishuToolResult(false, Map.of(), errorCode, errorMessage);
    }
}
