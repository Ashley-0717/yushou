package com.yushou.api.confirmation.dto;

import java.util.Map;

/**
 * 13.11 提交确认决策请求体。
 */
public record DecisionRequest(
        String decision,
        String comment,
        Map<String, Object> modifiedPayload,
        Integer version) {
}
