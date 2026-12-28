package com.yushou.api.admin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.AdminTenantService;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.admin.support.AdminAuthSupport;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.AdminPage;
import com.yushou.api.admin.support.AdminTime;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Tenant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 15.1 租户管理（平台管理员跨租户）。 */
@Service
@RequiredArgsConstructor
public class AdminTenantServiceImpl implements AdminTenantService {

    private final TenantMapper tenantMapper;
    private final AppUserMapper appUserMapper;
    private final AdminAuditRecorder audit;

    @Override
    public PageResult<AdminDtos.TenantVO> list(String status, String keyword, PageQuery query) {
        if (status != null && !status.isBlank() && !AdminCodes.TENANT_STATUS.contains(status)) {
            throw BizException.paramInvalid("invalid tenant status: " + status);
        }
        List<Tenant> rows = tenantMapper.selectList(new LambdaQueryWrapper<Tenant>()
                .eq(status != null && !status.isBlank(), Tenant::getStatus, status)
                .like(keyword != null && !keyword.isBlank(), Tenant::getName, keyword)
                .orderByDesc(Tenant::getCreatedAt));
        Map<Long, Integer> counts = userCounts();
        List<AdminDtos.TenantVO> list = rows.stream()
                .map(t -> toVO(t, counts.getOrDefault(t.getId(), 0))).toList();
        return AdminPage.of(list, query);
    }

    @Override
    public AdminDtos.TenantVO create(AdminRequests.TenantCreateRequest request) {
        if (request == null || request.getName() == null || request.getName().isBlank()) {
            throw BizException.paramMissing("name is required");
        }
        if (request.getFeishuTenantKey() == null || request.getFeishuTenantKey().isBlank()) {
            throw BizException.paramMissing("feishuTenantKey is required");
        }
        Long existing = tenantMapper.selectCount(new LambdaQueryWrapper<Tenant>()
                .eq(Tenant::getFeishuTenantKey, request.getFeishuTenantKey()));
        if (existing != null && existing > 0) {
            // 15.1：feishuTenantKey 重复返回 A0429
            throw BizException.of(ErrorCode.IDEMPOTENCY_CONFLICT,
                    "feishuTenantKey already exists: " + request.getFeishuTenantKey());
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Tenant tenant = new Tenant();
        tenant.setId(IdWorker.getId());
        tenant.setName(request.getName().trim());
        tenant.setStatus("ACTIVE");
        tenant.setFeishuTenantKey(request.getFeishuTenantKey().trim());
        tenant.setContactName(nullToEmpty(request.getContactName()));
        tenant.setContactEmail(nullToEmpty(request.getContactEmail()));
        tenant.setVersion(0);
        tenant.setCreatedAt(now);
        tenant.setUpdatedAt(now);
        tenantMapper.insert(tenant);
        audit.record("TENANT_CREATE", "tenant", String.valueOf(tenant.getId()));
        return toVO(tenant, 0);
    }

    @Override
    public AdminDtos.TenantVO update(String tenantId, AdminRequests.TenantUpdateRequest request) {
        if (request == null || request.getVersion() == null) {
            throw BizException.paramMissing("version is required");
        }
        long id = com.yushou.api.admin.support.AdminIds.require(tenantId, "tenantId");
        Tenant tenant = tenantMapper.selectById(id);
        if (tenant == null) {
            throw BizException.notFound("tenant not found: " + tenantId);
        }
        if (!request.getVersion().equals(tenant.getVersion())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "tenant version mismatch");
        }
        if (request.getStatus() != null && !request.getStatus().isBlank()) {
            if (!AdminCodes.TENANT_STATUS.contains(request.getStatus())) {
                throw BizException.paramInvalid("invalid tenant status: " + request.getStatus());
            }
            if (!"ACTIVE".equals(request.getStatus()) && id == AdminAuthSupport.tenantId()) {
                // 防自锁：平台管理员登录身份挂在租户内，停用/注销自己所在租户会导致无法再次登录
                throw BizException.of(ErrorCode.STATE_CONFLICT,
                        "cannot suspend or close current tenant",
                        "不能停用或注销当前登录账号所属的租户，请联系其他平台管理员处理。");
            }
            tenant.setStatus(request.getStatus());
        }
        if (request.getName() != null && !request.getName().isBlank()) {
            tenant.setName(request.getName().trim());
        }
        tenant.setVersion(tenant.getVersion() == null ? 1 : tenant.getVersion() + 1);
        tenant.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        tenantMapper.updateById(tenant);
        audit.record("TENANT_UPDATE", "tenant", tenantId);
        return toVO(tenant, countUsers(id));
    }

    private Map<Long, Integer> userCounts() {
        Map<Long, Integer> counts = new HashMap<>();
        List<AppUser> users = appUserMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AppUser>()
                        .select("tenant_id").isNotNull("tenant_id"));
        for (AppUser u : users) {
            // 部分列查询在整行为空时会返回 null 元素，这里同样兜底
            if (u != null && u.getTenantId() != null) {
                counts.merge(u.getTenantId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    private int countUsers(long tenantId) {
        Long count = appUserMapper.selectCount(new LambdaQueryWrapper<AppUser>()
                .eq(AppUser::getTenantId, tenantId));
        return count == null ? 0 : count.intValue();
    }

    private AdminDtos.TenantVO toVO(Tenant t, int userCount) {
        AdminDtos.TenantVO vo = new AdminDtos.TenantVO();
        vo.setTenantId(String.valueOf(t.getId()));
        vo.setName(t.getName());
        vo.setStatus(t.getStatus());
        vo.setFeishuTenantKey(t.getFeishuTenantKey());
        vo.setUserCount(userCount);
        vo.setVersion(t.getVersion());
        vo.setCreatedAt(AdminTime.format(t.getCreatedAt()));
        return vo;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
