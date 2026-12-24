package com.yushou.api.knowledge.dto;

import java.util.List;

/**
 * 知识库访问范围（KnowledgeBase.acl）：ALL 表示租户内所有登录用户。
 */
public record AclView(String scope, List<String> deptIds, List<String> roleCodes, List<String> userIds) {
}
