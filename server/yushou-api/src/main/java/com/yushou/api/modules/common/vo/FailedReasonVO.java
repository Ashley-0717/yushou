package com.yushou.api.modules.common.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

/**
 * 失败原因（会议/转写等对象的 failedReason 字段）。
 *
 * <p>无失败时整体序列化为 {@code {}}（接口文档 2.6 空对象约定），故使用 NON_NULL 并保持字段默认 null。</p>
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class FailedReasonVO {
    private String errorCode;
    private String errorMessage;
    private String userTip;
}
