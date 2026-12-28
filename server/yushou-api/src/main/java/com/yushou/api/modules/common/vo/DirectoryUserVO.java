package com.yushou.api.modules.common.vo;

/**
 * 人员检索结果（参与人选择器）：仅返回最小展示字段，不暴露手机号/状态等敏感信息。
 */
public record DirectoryUserVO(String userId, String name, String email) {
}
