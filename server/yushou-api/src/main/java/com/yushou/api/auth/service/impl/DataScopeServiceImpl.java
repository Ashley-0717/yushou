package com.yushou.api.auth.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.service.DataScopeService;
import com.yushou.api.auth.service.EffectiveDataScope;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.mapper.RoleMapper;
import com.yushou.model.dto.RoleDataScopeRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 统一数据范围解析实现：数据源为 role.data_scope / role.dept_ids（经 RoleMapper.selectDataScopes）。
 */
@Service
public class DataScopeServiceImpl implements DataScopeService {

    private static final Logger log = LoggerFactory.getLogger(DataScopeServiceImpl.class);

    private static final int RANK_SELF = 1;
    private static final int RANK_DEPT = 2;
    private static final int RANK_CUSTOM_DEPT = 3;
    private static final int RANK_ALL = 4;

    private final RoleMapper roleMapper;
    private final ObjectMapper objectMapper;

    public DataScopeServiceImpl(RoleMapper roleMapper, ObjectMapper objectMapper) {
        this.roleMapper = roleMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public EffectiveDataScope resolve(UserPrincipal user) {
        if (user == null) {
            return EffectiveDataScope.self();
        }
        long tenantId;
        long userId;
        try {
            tenantId = Long.parseLong(user.tenantId());
            userId = Long.parseLong(user.userId());
        } catch (RuntimeException e) {
            return EffectiveDataScope.self();
        }
        if (tenantId <= 0 || userId <= 0) {
            return EffectiveDataScope.self();
        }
        List<RoleDataScopeRow> rows;
        try {
            rows = roleMapper.selectDataScopes(tenantId, userId);
        } catch (RuntimeException e) {
            log.warn("data scope lookup failed, fallback to SELF: tenantId={}, userId={}, detail={}",
                    tenantId, userId, e.toString());
            return EffectiveDataScope.self();
        }
        if (rows == null || rows.isEmpty()) {
            return EffectiveDataScope.self();
        }

        String widest = "SELF";
        int widestRank = RANK_SELF;
        Set<String> customDeptIds = new LinkedHashSet<>();
        for (RoleDataScopeRow row : rows) {
            if (row == null) {
                continue;
            }
            String scope = normalize(row.getDataScope());
            int rank = rankOf(scope);
            if (rank > widestRank) {
                widest = scope;
                widestRank = rank;
            }
            if ("CUSTOM_DEPT".equals(scope)) {
                customDeptIds.addAll(parseDeptIds(row.getDeptIds()));
            }
        }

        if ("ALL".equals(widest)) {
            return new EffectiveDataScope("ALL", Set.of());
        }
        if ("CUSTOM_DEPT".equals(widest)) {
            if (StringUtils.hasText(user.deptId())) {
                customDeptIds.add(user.deptId().trim());
            }
            if (customDeptIds.isEmpty()) {
                return new EffectiveDataScope("DEPT", Set.of());
            }
            return new EffectiveDataScope("CUSTOM_DEPT", Set.copyOf(customDeptIds));
        }
        if ("DEPT".equals(widest)) {
            Set<String> deptIds = new LinkedHashSet<>();
            // 存在 CUSTOM_DEPT 角色但 DEPT 排名更高不可能发生；这里仍合并已收集的部门以兼容混合配置
            deptIds.addAll(customDeptIds);
            if (StringUtils.hasText(user.deptId())) {
                deptIds.add(user.deptId().trim());
            }
            return new EffectiveDataScope("DEPT", Set.copyOf(deptIds));
        }
        return EffectiveDataScope.self();
    }

    @Override
    public boolean isAllScope(UserPrincipal user) {
        return resolve(user).isAll();
    }

    @Override
    public boolean hasDeptScope(UserPrincipal user) {
        return resolve(user).hasDept();
    }

    @Override
    public Set<String> deptScopeIds(UserPrincipal user) {
        return resolve(user).deptIds();
    }

    @Override
    public boolean canAccess(UserPrincipal user, Long ownerUserId, String ownerDeptId) {
        if (user == null) {
            return false;
        }
        long currentUserId;
        try {
            currentUserId = Long.parseLong(user.userId());
        } catch (RuntimeException e) {
            return false;
        }
        return resolve(user).covers(currentUserId, ownerUserId, ownerDeptId);
    }

    private String normalize(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "SELF";
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        return switch (value) {
            case "ALL" -> "ALL";
            case "DEPT" -> "DEPT";
            case "CUSTOM_DEPT" -> "CUSTOM_DEPT";
            default -> "SELF";
        };
    }

    private int rankOf(String scope) {
        return switch (scope) {
            case "ALL" -> RANK_ALL;
            case "CUSTOM_DEPT" -> RANK_CUSTOM_DEPT;
            case "DEPT" -> RANK_DEPT;
            default -> RANK_SELF;
        };
    }

    private Set<String> parseDeptIds(String json) {
        if (!StringUtils.hasText(json)) {
            return Set.of();
        }
        try {
            List<Object> raw = objectMapper.readValue(json, new TypeReference<List<Object>>() {
            });
            if (raw == null || raw.isEmpty()) {
                return Set.of();
            }
            Set<String> result = new LinkedHashSet<>();
            for (Object item : raw) {
                if (item != null && StringUtils.hasText(String.valueOf(item))) {
                    result.add(String.valueOf(item).trim());
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("parse role dept_ids failed, ignore: {}", e.toString());
            return Set.of();
        }
    }
}
