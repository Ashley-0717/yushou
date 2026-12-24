package com.yushou.api.knowledge.dto;

import java.util.List;

/**
 * 7.2 / 7.4 请求体中的 ACL 结构。
 */
public record AclInput(String scope, List<String> deptIds, List<String> roleCodes, List<String> userIds) {
}
