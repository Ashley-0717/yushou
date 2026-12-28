package com.yushou.api.knowledge.service;

import com.yushou.api.knowledge.dto.AclOptionsResponse;

/**
 * 7.11 知识库可见范围（ACL）选择器选项：当前租户的部门、角色与在职成员。
 */
public interface KnowledgeBaseAclOptionService {

    AclOptionsResponse aclOptions();
}
