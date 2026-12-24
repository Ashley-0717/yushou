package com.yushou.api.workbench.dto;

public record RecommendedTemplate(
        String templateId,
        String name,
        String scene,
        String scope,
        String updatedAt) {
}
