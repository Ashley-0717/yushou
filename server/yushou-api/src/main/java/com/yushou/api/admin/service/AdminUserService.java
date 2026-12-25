package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;

import java.util.List;

/** 15.2 organization, user and permission. */
public interface AdminUserService {

    AdminDtos.SyncJobVO syncOrganization(AdminRequests.OrganizationSyncRequest request);

    List<AdminDtos.DepartmentVO> departments(String parentId, String keyword);

    PageResult<AdminDtos.AdminUserVO> users(String deptId, String status, String keyword, PageQuery query);

    AdminDtos.AdminUserVO updateStatus(String userId, AdminRequests.UserStatusRequest request);

    AdminDtos.UserRoleResult updateRoles(String userId, AdminRequests.UserRolesRequest request);

    List<AdminDtos.PermissionModuleVO> permissions();
}
