package com.yushou.api.knowledge.dto;

/**
 * KnowledgeBase 对象（接口文档第七章）。
 */
public record KnowledgeBaseView(
        String kbId,
        String name,
        String description,
        AclView acl,
        String sensitivityLevel,
        boolean enabled,
        String ownerId,
        String ownerName,
        int documentCount,
        int chunkCount,
        String embeddingModel,
        String indexStatus,
        int indexVersion,
        int version,
        String createdAt,
        String updatedAt) {
}
