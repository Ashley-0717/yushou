package com.yushou.api.knowledge.dto;

/**
 * 7.4 修改知识库请求体：字段均可选（未传不改），version 必填用于乐观锁。
 */
public record UpdateKnowledgeBaseRequest(
        String name,
        String description,
        AclInput acl,
        String sensitivityLevel,
        String embeddingModel,
        Boolean enabled,
        Integer version) {
}
