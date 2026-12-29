package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;

import java.util.List;

/** 15.2 organization, user and permission. */
public interface AdminUserService {

    /** 15.2 受控开通成员并绑定飞书身份（V1.1）。 */
    AdminDtos.AdminUserVO provision(AdminRequests.UserProvisionRequest request);

    /** 15.2 查询扫码认领待开通申请（V1.2）。 */
    List<AdminDtos.ProvisionRequestVO> provisionRequests();

    /** 15.2 一键批准扫码认领申请（V1.2）。 */
    AdminDtos.AdminUserVO approveProvisionRequest(String requestId, AdminRequests.ApproveProvisionRequest request);

    AdminDtos.SyncJobVO syncOrganization(AdminRequests.OrganizationSyncRequest request);

    List<AdminDtos.DepartmentVO> departments(String parentId, String keyword);

    /** 15.2 新建部门（最小维护；department manager 不可操作）。 */
    AdminDtos.DepartmentVO createDepartment(AdminRequests.DepartmentCreateRequest request);

    /** 15.2 部门改名（最小维护，不支持删除与层级调整）。 */
    AdminDtos.DepartmentVO updateDepartment(String deptId, AdminRequests.DepartmentUpdateRequest request);

    PageResult<AdminDtos.AdminUserVO> users(String deptId, String status, String keyword, PageQuery query);

    AdminDtos.AdminUserVO updateStatus(String userId, AdminRequests.UserStatusRequest request);

    AdminDtos.UserRoleResult updateRoles(String userId, AdminRequests.UserRolesRequest request);

    List<AdminDtos.PermissionModuleVO> permissions();
}
