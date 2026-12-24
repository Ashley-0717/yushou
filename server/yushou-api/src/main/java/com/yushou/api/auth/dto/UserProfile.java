package com.yushou.api.auth.dto;

import java.util.List;

/**
 * 公共对象 UserProfile（接口文档第五章 5.1/5.4 返回）。
 */
public record UserProfile(
        String userId,
        String name,
        String avatarUrl,
        String email,
        String tenantId,
        String tenantName,
        String deptId,
        String deptName,
        List<String> roles,
        List<String> permissions,
        int sessionVersion) {
}
