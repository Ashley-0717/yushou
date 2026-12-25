package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;

/** 15.1 租户管理（平台管理员跨租户）。 */
public interface AdminTenantService {

    PageResult<AdminDtos.TenantVO> list(String status, String keyword, PageQuery query);

    AdminDtos.TenantVO create(AdminRequests.TenantCreateRequest request);

    AdminDtos.TenantVO update(String tenantId, AdminRequests.TenantUpdateRequest request);
}
