package com.yushou.api.knowledge.dto;

/**
 * 7.3 知识库详情：KnowledgeBase 对象 + indexInfo。
 */
public record KnowledgeBaseDetail(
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
        String updatedAt,
        IndexInfo indexInfo) {
}
