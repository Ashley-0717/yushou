package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;

import java.util.List;

/** 15.3 role management. */
public interface AdminRoleService {

    List<AdminDtos.RoleVO> list(String keyword);

    AdminDtos.RoleVO create(AdminRequests.RoleUpsertRequest request);

    AdminDtos.RoleVO update(String roleId, AdminRequests.RoleUpsertRequest request);

    void delete(String roleId);
}
