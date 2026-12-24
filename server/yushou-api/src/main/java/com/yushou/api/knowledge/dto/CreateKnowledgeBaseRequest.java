package com.yushou.api.knowledge.dto;

/**
 * 7.2 创建知识库请求体。
 */
public record CreateKnowledgeBaseRequest(
        String name,
        String description,
        AclInput acl,
        String sensitivityLevel,
        String embeddingModel,
        Boolean enabled) {
}
