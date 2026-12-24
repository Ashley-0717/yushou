package com.yushou.api.workbench.dto;

import java.util.List;

public record SceneEntry(
        String scene,
        String name,
        String description,
        boolean enabled,
        int sort,
        List<RecommendedTemplate> recommendedTemplates) {
}
