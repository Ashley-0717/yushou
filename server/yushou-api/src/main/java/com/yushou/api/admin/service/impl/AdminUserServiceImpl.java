package com.yushou.api.admin.service.impl;

import com.yushou.api.admin.service.AdminUserService;
import com.yushou.api.auth.support.ProvisionRequestStore;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.DepartmentMapper;
import com.yushou.mapper.OrganizationSyncJobMapper;
import com.yushou.mapper.PermissionMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.mapper.UserRoleMapper;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.admin.support.AdminAuthSupport;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.AdminIds;
import com.yushou.api.admin.support.AdminJson;
import com.yushou.api.admin.support.AdminPage;
import com.yushou.api.admin.support.AdminTime;
import com.yushou.api.admin.support.Masking;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Department;
import com.yushou.model.entity.OrganizationSyncJob;
import com.yushou.model.entity.Permission;
import com.yushou.model.entity.Role;
import com.yushou.model.entity.Tenant;
import com.yushou.model.entity.UserIdentity;
import com.yushou.model.entity.UserRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 15.2 组织、用户与权限目录（6 端点）。 */
@Service
@RequiredArgsConstructor
public class AdminUserServiceImpl implements AdminUserService {

    /** 角色授予矩阵：平台管理员可授予全部角色；管理者可授予员工/部门主管/管理者/安全审计员；部门主管仅可授予员工。 */
    private static final Set<String> EXECUTIVE_GRANTABLE_ROLES = Set.of(
            "EMPLOYEE", "DEPT_MANAGER", "EXECUTIVE", "SECURITY_AUDITOR");
    private static final Set<String> DEPT_MANAGER_GRANTABLE_ROLES = Set.of("EMPLOYEE");

    private final DepartmentMapper departmentMapper;
    private final AppUserMapper appUserMapper;
    private final RoleMapper roleMapper;
    private final UserRoleMapper userRoleMapper;
    private final PermissionMapper permissionMapper;
    private final OrganizationSyncJobMapper syncJobMapper;
    private final UserIdentityMapper identityMapper;
    private final TenantMapper tenantMapper;
    private final ProvisionRequestStore provisionRequestStore;
    private final AdminAuditRecorder audit;

    /** 15.2 受控开通成员并绑定飞书身份（接口设计文档 V1.1）。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AdminDtos.AdminUserVO provision(AdminRequests.UserProvisionRequest request) {
        if (request == null) {
            throw BizException.paramMissing("request body is required");
        }
        if (!StringUtils.hasText(request.getName())) {
            throw BizException.paramMissing("name is required");
        }
        if (!StringUtils.hasText(request.getOpenId())) {
            throw BizException.paramMissing("openId is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        Tenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null || !"ACTIVE".equals(tenant.getStatus())) {
            throw BizException.notFound("tenant not found or inactive: " + tenantId);
        }
        String openId = request.getOpenId().trim();
        String unionId = request.getUnionId() == null ? "" : request.getUnionId().trim();
        if (identityMapper.selectOne(new LambdaQueryWrapper<UserIdentity>()
                .eq(UserIdentity::getTenantId, tenantId)
                .eq(UserIdentity::getProvider, "FEISHU")
                .eq(UserIdentity::getOpenId, openId)
                .last("LIMIT 1")) != null) {
            throw BizException.idempotencyConflict("feishu openId already bound");
        }
        if (StringUtils.hasText(unionId) && identityMapper.selectOne(new LambdaQueryWrapper<UserIdentity>()
                .eq(UserIdentity::getTenantId, tenantId)
                .eq(UserIdentity::getProvider, "FEISHU")
                .eq(UserIdentity::getUnionId, unionId)
                .last("LIMIT 1")) != null) {
            throw BizException.idempotencyConflict("feishu unionId already bound");
        }
        Long deptId = null;
        if (StringUtils.hasText(request.getDeptId())) {
            long parsedDeptId = AdminIds.require(request.getDeptId(), "deptId");
            Department dept = departmentMapper.selectById(parsedDeptId);
            if (dept == null || !java.util.Objects.equals(dept.getTenantId(), tenantId)) {
                throw BizException.notFound("department not found: " + parsedDeptId);
            }
            deptId = parsedDeptId;
        }
        if (isDeptManagerActor()) {
            Long ownDeptId = currentActorDeptId();
            if (deptId == null) {
                deptId = ownDeptId;
            } else if (!Objects.equals(deptId, ownDeptId)) {
                throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                        "dept manager can only manage users in own department");
            }
        }
        Map<Long, Role> roles = roleMap(tenantId);
        List<Long> roleIds = new ArrayList<>();
        if (request.getRoleIds() == null || request.getRoleIds().isEmpty()) {
            Role employee = roles.values().stream()
                    .filter(r -> "EMPLOYEE".equals(r.getCode())).findFirst()
                    .orElseThrow(() -> BizException.notFound("default role EMPLOYEE not found"));
            roleIds.add(employee.getId());
        } else {
            for (String rid : request.getRoleIds()) {
                long parsed = AdminIds.require(rid, "roleId");
                if (!roles.containsKey(parsed)) {
                    throw BizException.notFound("unknown roleId: " + rid);
                }
                if (!roleIds.contains(parsed)) {
                    roleIds.add(parsed);
                }
            }
        }
        // 按角色授予矩阵校验：平台管理员可授全部，管理者限 4 个业务角色，部门主管仅可授员工
        requireCanGrantRoles(roles, roleIds);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        AppUser user = new AppUser();
        user.setId(IdWorker.getId());
        user.setTenantId(tenantId);
        user.setDeptId(deptId);
        user.setName(request.getName().trim());
        user.setEmail(request.getEmail() == null ? "" : request.getEmail().trim());
        user.setStatus("ACTIVE");
        user.setSessionVersion(0);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        appUserMapper.insert(user);

        UserIdentity identity = new UserIdentity();
        identity.setId(IdWorker.getId());
        identity.setTenantId(tenantId);
        identity.setUserId(user.getId());
        identity.setProvider("FEISHU");
        identity.setOpenId(openId);
        identity.setUnionId(unionId);
        identity.setCreatedAt(now);
        identity.setUpdatedAt(now);
        identityMapper.insert(identity);

        for (Long roleId : roleIds) {
            UserRole ur = new UserRole();
            ur.setTenantId(tenantId);
            ur.setUserId(user.getId());
            ur.setRoleId(roleId);
            ur.setCreatedAt(now);
            userRoleMapper.insert(ur);
        }
        audit.record("USER_PROVISION", "app_user", String.valueOf(user.getId()), sha256(openId));
        return toUserVO(user, deptNames(tenantId), roles, Map.of(user.getId(), roleIds));
    }

    /** 15.2 查询当前租户 24h 内扫码认领待开通申请（接口设计文档 V1.2）。 */
    @Override
    public List<AdminDtos.ProvisionRequestVO> provisionRequests() {
        requireActiveTenant();
        if (isDeptManagerActor()) {
            return List.of();
        }
        return provisionRequestStore.list(AdminAuthSupport.tenantId()).stream()
                .map(AdminUserServiceImpl::toProvisionRequestVO).toList();
    }

    /** 15.2 一键批准扫码认领申请，复用受控开通事务与审计（接口设计文档 V1.2）。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AdminDtos.AdminUserVO approveProvisionRequest(String requestId,
                                                         AdminRequests.ApproveProvisionRequest request) {
        long tenantId = requireActiveTenant();
        ProvisionRequestStore.ProvisionRequest found = provisionRequestStore.find(tenantId, requestId)
                .orElseThrow(() -> BizException.notFound("provision request not found or expired: " + requestId));
        AdminRequests.UserProvisionRequest payload = new AdminRequests.UserProvisionRequest();
        payload.setName(found.name());
        payload.setOpenId(found.openId());
        payload.setUnionId(found.unionId());
        payload.setEmail(request != null && StringUtils.hasText(request.getEmail())
                ? request.getEmail() : found.email());
        payload.setDeptId(request == null ? null : request.getDeptId());
        payload.setRoleIds(request == null ? null : request.getRoleIds());
        AdminDtos.AdminUserVO vo = provision(payload);
        provisionRequestStore.remove(tenantId, found.openId());
        return vo;
    }

    private long requireActiveTenant() {
        long tenantId = AdminAuthSupport.tenantId();
        Tenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null || !"ACTIVE".equals(tenant.getStatus())) {
            throw BizException.notFound("tenant not found or inactive: " + tenantId);
        }
        return tenantId;
    }

    private static AdminDtos.ProvisionRequestVO toProvisionRequestVO(ProvisionRequestStore.ProvisionRequest r) {
        AdminDtos.ProvisionRequestVO vo = new AdminDtos.ProvisionRequestVO();
        vo.setRequestId(ProvisionRequestStore.requestIdOf(r.openId()));
        vo.setName(r.name());
        vo.setOpenIdMasked(ProvisionRequestStore.maskOpenId(r.openId()));
        vo.setUnionIdMasked(ProvisionRequestStore.maskOpenId(r.unionId()));
        vo.setEmailMasked(Masking.email(r.email()));
        vo.setTenantKey(r.tenantKey());
        vo.setRequestedAt(formatMillis(r.requestedAt()));
        vo.setRequestCount(r.requestCount());
        vo.setExpireAt(formatMillis(r.requestedAt() + Duration.ofHours(24).toMillis()));
        return vo;
    }

    private static String formatMillis(long millis) {
        return AdminTime.format(OffsetDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    /** 15.2 组织同步：登记异步任务，实际飞书通讯录拉取由 B3 集成层消费。 */
    @Override
    public AdminDtos.SyncJobVO syncOrganization(AdminRequests.OrganizationSyncRequest request) {
        if (isDeptManagerActor()) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                    "dept manager cannot trigger organization sync");
        }
        String mode = request == null ? null : request.getMode();
        if (mode == null || mode.isBlank()) {
            mode = "INCREMENTAL";
        }
        if (!AdminCodes.SYNC_MODES.contains(mode)) {
            throw BizException.paramInvalid("invalid organization sync mode: " + mode);
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OrganizationSyncJob job = new OrganizationSyncJob();
        job.setId(IdWorker.getId());
        job.setTenantId(AdminAuthSupport.tenantId());
        job.setMode(mode);
        job.setStatus("PENDING");
        job.setStats(AdminJson.stringify(Map.of("created", 0, "updated", 0, "disabled", 0)));
        job.setCreatedBy(AdminAuthSupport.userId());
        job.setCreatedAt(now);
        syncJobMapper.insert(job);
        audit.record("ORGANIZATION_SYNC", "organization_sync_job", String.valueOf(job.getId()));

        AdminDtos.SyncJobVO vo = new AdminDtos.SyncJobVO();
        vo.setJobId(String.valueOf(job.getId()));
        vo.setMode(job.getMode());
        vo.setStatus(job.getStatus());
        vo.setStats(AdminJson.objectMap(job.getStats()));
        vo.setCreatedAt(AdminTime.format(job.getCreatedAt()));
        return vo;
    }

    /** 15.2 部门平铺列表（前端组装树）。 */
    @Override
    public List<AdminDtos.DepartmentVO> departments(String parentId, String keyword) {
        long tenantId = AdminAuthSupport.tenantId();
        Long parent = parentId == null || parentId.isBlank()
                ? null : AdminIds.require(parentId, "parentId");
        List<Department> rows = departmentMapper.selectList(new LambdaQueryWrapper<Department>()
                .eq(Department::getTenantId, tenantId)
                .eq(parent != null, Department::getParentId, parent)
                .like(keyword != null && !keyword.isBlank(), Department::getName, keyword)
                .orderByAsc(Department::getSortNo));
        Map<Long, Integer> memberCounts = memberCounts(tenantId);
        return rows.stream()
                .map(d -> toDepartmentVO(d, memberCounts.getOrDefault(d.getId(), 0)))
                .toList();
    }

    /** 15.2 新建部门（最小维护：可选上级，不做删除；部门主管无管理权限）。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AdminDtos.DepartmentVO createDepartment(AdminRequests.DepartmentCreateRequest request) {
        requireDepartmentManageActor();
        if (request == null) {
            throw BizException.paramMissing("request body is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        String name = normalizeDepartmentName(request.getName());
        if (request.getSort() != null && (request.getSort() < 0 || request.getSort() > 9999)) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "sort must be between 0 and 9999",
                    "排序值需在 0~9999 之间。");
        }
        requireDepartmentNameAvailable(tenantId, name, null);
        Department parent = null;
        if (StringUtils.hasText(request.getParentId())) {
            long parentId = AdminIds.require(request.getParentId(), "parentId");
            parent = requireDepartment(parentId, tenantId);
        }
        long id = IdWorker.getId();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Department dept = new Department();
        dept.setId(id);
        dept.setTenantId(tenantId);
        dept.setParentId(parent == null ? null : parent.getId());
        dept.setName(name);
        dept.setSortNo(request.getSort() == null ? 0 : request.getSort());
        dept.setLeaderName("");
        dept.setPath(parent == null
                ? "/" + id + "/"
                : (parent.getPath() == null ? "" : parent.getPath()) + id + "/");
        dept.setDepth(parent == null ? 0 : (parent.getDepth() == null ? 0 : parent.getDepth()) + 1);
        dept.setStatus("ACTIVE");
        dept.setCreatedAt(now);
        dept.setUpdatedAt(now);
        departmentMapper.insert(dept);
        audit.record("DEPARTMENT_CREATE", "department", String.valueOf(id));
        return toDepartmentVO(dept, 0);
    }

    /** 15.2 部门改名（最小维护，不支持删除与层级调整）。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AdminDtos.DepartmentVO updateDepartment(String deptId, AdminRequests.DepartmentUpdateRequest request) {
        requireDepartmentManageActor();
        if (request == null) {
            throw BizException.paramMissing("request body is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(deptId, "deptId");
        Department dept = requireDepartment(id, tenantId);
        String name = normalizeDepartmentName(request.getName());
        if (name.equals(dept.getName())) {
            return toDepartmentVO(dept, memberCounts(tenantId).getOrDefault(id, 0));
        }
        requireDepartmentNameAvailable(tenantId, name, id);
        dept.setName(name);
        dept.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        departmentMapper.updateById(dept);
        audit.record("DEPARTMENT_UPDATE", "department", String.valueOf(id));
        return toDepartmentVO(dept, memberCounts(tenantId).getOrDefault(id, 0));
    }

    private void requireDepartmentManageActor() {
        if (isDeptManagerActor()) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                    "dept manager cannot manage departments",
                    "部门主管无权新建或修改部门，请联系租户管理员或平台管理员。");
        }
    }

    private String normalizeDepartmentName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "department name is required", "请填写部门名称。");
        }
        if (name.length() > 64) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "department name must be 1-64 characters",
                    "部门名称不能超过 64 个字符。");
        }
        return name;
    }

    private void requireDepartmentNameAvailable(long tenantId, String name, Long excludeId) {
        Long count = departmentMapper.selectCount(new LambdaQueryWrapper<Department>()
                .eq(Department::getTenantId, tenantId)
                .eq(Department::getName, name)
                .ne(excludeId != null, Department::getId, excludeId));
        if (count != null && count > 0) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "department name already exists: " + name,
                    "已存在同名部门，请更换部门名称。");
        }
    }

    private Department requireDepartment(long id, long tenantId) {
        Department dept = departmentMapper.selectById(id);
        if (dept == null || !Objects.equals(dept.getTenantId(), tenantId)) {
            throw BizException.notFound("department not found: " + id);
        }
        return dept;
    }

    private AdminDtos.DepartmentVO toDepartmentVO(Department d, int memberCount) {
        AdminDtos.DepartmentVO vo = new AdminDtos.DepartmentVO();
        vo.setDeptId(String.valueOf(d.getId()));
        vo.setName(d.getName());
        vo.setParentId(d.getParentId() == null ? null : String.valueOf(d.getParentId()));
        vo.setSort(d.getSortNo());
        vo.setLeaderId(d.getLeaderId() == null ? null : String.valueOf(d.getLeaderId()));
        vo.setLeaderName(d.getLeaderName());
        vo.setMemberCount(memberCount);
        return vo;
    }

    /** 15.2 用户分页目录（邮箱/手机号脱敏）。 */
    @Override
    public PageResult<AdminDtos.AdminUserVO> users(String deptId, String status, String keyword, PageQuery query) {
        long tenantId = AdminAuthSupport.tenantId();
        if (status != null && !status.isBlank() && !AdminCodes.USER_STATUS.contains(status)) {
            throw BizException.paramInvalid("invalid user status: " + status);
        }
        Long dept = deptId == null || deptId.isBlank() ? null : AdminIds.require(deptId, "deptId");
        if (isDeptManagerActor()) {
            Long ownDept = currentActorDeptId();
            if (ownDept == null) {
                return AdminPage.of(List.of(), query);
            }
            dept = ownDept;
        }
        List<AppUser> rows = appUserMapper.selectList(new LambdaQueryWrapper<AppUser>()
                .eq(AppUser::getTenantId, tenantId)
                .eq(dept != null, AppUser::getDeptId, dept)
                .eq(status != null && !status.isBlank(), AppUser::getStatus, status)
                .and(keyword != null && !keyword.isBlank(), w -> w
                        .like(AppUser::getName, keyword).or().like(AppUser::getEmail, keyword))
                .orderByDesc(AppUser::getCreatedAt));
        Map<Long, String> deptNames = deptNames(tenantId);
        Map<Long, Role> roles = roleMap(tenantId);
        Map<Long, List<Long>> userRoles = userRoleMap(tenantId, roles.keySet());
        List<AdminDtos.AdminUserVO> list = rows.stream()
                .map(u -> toUserVO(u, deptNames, roles, userRoles)).toList();
        return AdminPage.of(list, query);
    }

    /** 15.2 启用/禁用/离职：同步递增 sessionVersion 使旧 JWT 立即失效。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AdminDtos.AdminUserVO updateStatus(String userId, AdminRequests.UserStatusRequest request) {
        String status = request == null ? null : request.getStatus();
        if (!AdminCodes.USER_STATUS.contains(status)) {
            throw BizException.paramInvalid("invalid user status: " + status);
        }
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(userId, "userId");
        AppUser user = requireUser(id, tenantId);
        requireCanManageTarget(user, roleMap(tenantId));
        requireNotDisablingSelf(id, status);
        user.setStatus(status);
        user.setSessionVersion((user.getSessionVersion() == null ? 0 : user.getSessionVersion()) + 1);
        user.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        appUserMapper.updateById(user);
        audit.record("USER_STATUS_UPDATE", "app_user", userId);
        return toUserVO(user, deptNames(tenantId), roleMap(tenantId),
                userRoleMap(tenantId, roleMap(tenantId).keySet()));
    }

    /** 15.2 全量覆盖角色并递增 sessionVersion（⚠二次验证在 Controller 校验）。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AdminDtos.UserRoleResult updateRoles(String userId, AdminRequests.UserRolesRequest request) {
        if (request == null || request.getRoleIds() == null) {
            throw BizException.paramMissing("roleIds is required");
        }
        if (request.getVersion() == null) {
            throw BizException.paramMissing("version is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(userId, "userId");
        AppUser user = requireUser(id, tenantId);
        int currentVersion = user.getSessionVersion() == null ? 0 : user.getSessionVersion();
        if (request.getVersion() != currentVersion) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "user sessionVersion mismatch");
        }
        Map<Long, Role> roles = roleMap(tenantId);
        List<Long> roleIds = new ArrayList<>();
        for (String rid : request.getRoleIds()) {
            long parsed = AdminIds.require(rid, "roleId");
            if (!roles.containsKey(parsed)) {
                throw BizException.paramInvalid("unknown roleId: " + rid);
            }
            if (!roleIds.contains(parsed)) {
                roleIds.add(parsed);
            }
        }
        requireCanManageTarget(user, roles);
        requireCanGrantRoles(roles, roleIds);
        requireNotRemoveLastPlatformAdmin(tenantId, id, roles, roleIds);
        userRoleMapper.delete(new LambdaQueryWrapper<UserRole>()
                .eq(UserRole::getTenantId, tenantId).eq(UserRole::getUserId, id));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        for (Long rid : roleIds) {
            UserRole ur = new UserRole();
            ur.setTenantId(tenantId);
            ur.setUserId(id);
            ur.setRoleId(rid);
            ur.setCreatedAt(now);
            userRoleMapper.insert(ur);
        }
        user.setSessionVersion(currentVersion + 1);
        user.setUpdatedAt(now);
        appUserMapper.updateById(user);
        audit.record("USER_ROLE_UPDATE", "app_user", userId);

        AdminDtos.UserRoleResult result = new AdminDtos.UserRoleResult();
        result.setUserId(String.valueOf(id));
        result.setRoleCodes(roleIds.stream().map(r -> roles.get(r).getCode()).toList());
        result.setSessionVersion(user.getSessionVersion());
        return result;
    }

    /** 15.2 权限目录（按模块分组，供角色配置页使用）。 */
    @Override
    public List<AdminDtos.PermissionModuleVO> permissions() {
        List<Permission> rows = permissionMapper.selectList(new LambdaQueryWrapper<Permission>()
                .orderByAsc(Permission::getModule).orderByAsc(Permission::getSortNo));
        Map<String, AdminDtos.PermissionModuleVO> grouped = new LinkedHashMap<>();
        for (Permission p : rows) {
            AdminDtos.PermissionModuleVO module = grouped.computeIfAbsent(p.getModule(), k -> {
                AdminDtos.PermissionModuleVO vo = new AdminDtos.PermissionModuleVO();
                vo.setModule(p.getModule());
                vo.setModuleName(p.getModuleName());
                vo.setPermissions(new ArrayList<>());
                return vo;
            });
            AdminDtos.PermissionItemVO item = new AdminDtos.PermissionItemVO();
            item.setCode(p.getCode());
            item.setName(p.getName());
            item.setDescription(p.getDescription());
            module.getPermissions().add(item);
        }
        return new ArrayList<>(grouped.values());
    }

    /**
     * 非平台管理员不得管理超出自身可授予范围的角色账号（如管理者不得管理平台管理员/知识库管理员账号），
     * 部门主管仅可管理本部门的员工账号。
     */
    private void requireCanManageTarget(AppUser target, Map<Long, Role> roles) {
        if (isPlatformAdminActor()) {
            return;
        }
        long tenantId = target.getTenantId() == null ? AdminAuthSupport.tenantId() : target.getTenantId();
        if (isDeptManagerActor()) {
            Long ownDept = currentActorDeptId();
            if (ownDept == null || !Objects.equals(ownDept, target.getDeptId())) {
                throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                        "dept manager can only manage users in own department");
            }
        }
        Set<String> grantable = grantableRoleCodes();
        List<UserRole> bindings = userRoleMapper.selectList(new LambdaQueryWrapper<UserRole>()
                .eq(UserRole::getTenantId, tenantId).eq(UserRole::getUserId, target.getId()));
        boolean targetHasNonGrantableRole = bindings != null && bindings.stream()
                .map(UserRole::getRoleId)
                .map(roles::get)
                .filter(Objects::nonNull)
                .map(Role::getCode)
                .anyMatch(code -> grantable == null || code == null || !grantable.contains(code));
        if (targetHasNonGrantableRole) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                    "cannot manage user with roles outside grantable scope");
        }
    }

    /** 当前操作者可授予的角色编码集合；返回 null 表示平台管理员（可授予全部角色）。 */
    private Set<String> grantableRoleCodes() {
        UserPrincipal principal = AuthContext.require();
        Set<String> actorRoles = principal.roles() == null ? Set.of() : principal.roles();
        if (actorRoles.contains("PLATFORM_ADMIN")) {
            return null;
        }
        Set<String> grantable = new HashSet<>();
        if (actorRoles.contains("EXECUTIVE")) {
            grantable.addAll(EXECUTIVE_GRANTABLE_ROLES);
        }
        if (actorRoles.contains("DEPT_MANAGER")) {
            grantable.addAll(DEPT_MANAGER_GRANTABLE_ROLES);
        }
        return grantable;
    }

    /** 按角色授予矩阵校验本次请求中的角色是否可被当前操作者授予。 */
    private void requireCanGrantRoles(Map<Long, Role> roles, List<Long> roleIds) {
        Set<String> grantable = grantableRoleCodes();
        if (grantable == null) {
            return;
        }
        for (Long roleId : roleIds) {
            Role role = roles.get(roleId);
            if (role != null && (role.getCode() == null || !grantable.contains(role.getCode()))) {
                throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                        "role cannot be granted: " + role.getCode());
            }
        }
    }

    /**
     * 防自锁：禁止把当前登录账号置为 DISABLED/LEFT，否则会立即踢掉自己的会话并失去后台入口，
     * 只能改库恢复。
     */
    private void requireNotDisablingSelf(long targetUserId, String status) {
        if ("ACTIVE".equals(status)) {
            return;
        }
        if (targetUserId == AdminAuthSupport.userId()) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "cannot disable current login account",
                    "不能停用或移出当前登录的账号，请由其他平台管理员操作。");
        }
    }

    /**
     * 防自锁：若本次角色调整会移除目标账号的 PLATFORM_ADMIN，且目标账号是该租户最后一个
     * 启用中的平台管理员，则拒绝，避免管理后台再无账号可进入（只能改库恢复）。
     */
    private void requireNotRemoveLastPlatformAdmin(long tenantId, long targetUserId, Map<Long, Role> roles,
                                                   List<Long> newRoleIds) {
        Long platformAdminRoleId = roles.values().stream()
                .filter(r -> "PLATFORM_ADMIN".equals(r.getCode()))
                .map(Role::getId)
                .findFirst().orElse(null);
        if (platformAdminRoleId == null || newRoleIds.contains(platformAdminRoleId)) {
            return;
        }
        List<UserRole> bindings = userRoleMapper.selectList(new LambdaQueryWrapper<UserRole>()
                .eq(UserRole::getTenantId, tenantId).eq(UserRole::getUserId, targetUserId));
        boolean targetIsPlatformAdmin = bindings != null && bindings.stream()
                .anyMatch(b -> platformAdminRoleId.equals(b.getRoleId()));
        if (!targetIsPlatformAdmin) {
            return;
        }
        List<UserRole> holderBindings = userRoleMapper.selectList(new LambdaQueryWrapper<UserRole>()
                .eq(UserRole::getTenantId, tenantId).eq(UserRole::getRoleId, platformAdminRoleId));
        long otherActiveHolders = holderBindings == null ? 0 : holderBindings.stream()
                .map(UserRole::getUserId)
                .filter(uid -> uid != null && !Objects.equals(uid, targetUserId))
                .distinct()
                .filter(uid -> {
                    AppUser holder = appUserMapper.selectById(uid);
                    return holder != null && "ACTIVE".equals(holder.getStatus());
                })
                .count();
        if (otherActiveHolders == 0) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "cannot remove last PLATFORM_ADMIN of tenant",
                    "不能移除最后一个平台管理员，请先为其他账号授予平台管理员角色。");
        }
    }

    private boolean isPlatformAdminActor() {
        UserPrincipal principal = AuthContext.require();
        return principal.roles() != null && principal.roles().contains("PLATFORM_ADMIN");
    }

    /** 部门主管且不具备管理者/平台管理员更高角色时，仅能管理本部门员工账号。 */
    private boolean isDeptManagerActor() {
        UserPrincipal principal = AuthContext.require();
        Set<String> roles = principal.roles();
        return roles != null && roles.contains("DEPT_MANAGER")
                && !roles.contains("EXECUTIVE")
                && !roles.contains("PLATFORM_ADMIN");
    }

    private Long currentActorDeptId() {
        String deptId = AuthContext.require().deptId();
        if (!StringUtils.hasText(deptId)) {
            return null;
        }
        try {
            return Long.parseLong(deptId.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private AppUser requireUser(long id, long tenantId) {
        AppUser user = appUserMapper.selectById(id);
        if (user == null || !java.util.Objects.equals(user.getTenantId(), tenantId)) {
            throw BizException.notFound("user not found: " + id);
        }
        return user;
    }

    private AdminDtos.AdminUserVO toUserVO(AppUser u, Map<Long, String> deptNames,
                                           Map<Long, Role> roles, Map<Long, List<Long>> userRoles) {
        AdminDtos.AdminUserVO vo = new AdminDtos.AdminUserVO();
        vo.setUserId(String.valueOf(u.getId()));
        vo.setName(u.getName());
        vo.setEmail(Masking.email(u.getEmail()));
        // mobile_cipher 为密文，不解密、只给脱敏占位（接口文档 15.2）
        vo.setMobile("****");
        vo.setDeptId(u.getDeptId() == null ? null : String.valueOf(u.getDeptId()));
        vo.setDeptName(deptNames.get(u.getDeptId()));
        List<String> codes = new ArrayList<>();
        for (Long rid : userRoles.getOrDefault(u.getId(), List.of())) {
            Role role = roles.get(rid);
            if (role != null && role.getCode() != null) {
                codes.add(role.getCode());
            }
        }
        vo.setRoleCodes(codes);
        vo.setStatus(u.getStatus());
        vo.setSessionVersion(u.getSessionVersion() == null ? 0 : u.getSessionVersion());
        vo.setCreatedAt(AdminTime.format(u.getCreatedAt()));
        return vo;
    }

    private Map<Long, String> deptNames(long tenantId) {
        return departmentMapper.selectList(new LambdaQueryWrapper<Department>()
                        .eq(Department::getTenantId, tenantId)).stream()
                .collect(Collectors.toMap(Department::getId, Department::getName, (a, b) -> a));
    }

    private Map<Long, Integer> memberCounts(long tenantId) {
        Map<Long, Integer> counts = new HashMap<>();
        // 仅取 dept_id 做计数：无部门的用户（dept_id IS NULL）在部分列查询下整行为空，
        // 会被 MyBatis 映射成 null 元素，必须过滤并在循环内兜底，否则 15.2 部门列表 NPE 500。
        for (AppUser u : appUserMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AppUser>()
                        .select("dept_id").eq("tenant_id", tenantId).isNotNull("dept_id"))) {
            if (u != null && u.getDeptId() != null) {
                counts.merge(u.getDeptId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    private Map<Long, Role> roleMap(long tenantId) {
        return roleMapper.selectList(new LambdaQueryWrapper<Role>()
                        .eq(Role::getTenantId, tenantId)).stream()
                .collect(Collectors.toMap(Role::getId, r -> r, (a, b) -> a));
    }

    private Map<Long, List<Long>> userRoleMap(long tenantId, Set<Long> validRoleIds) {
        Map<Long, List<Long>> map = new HashMap<>();
        for (UserRole ur : userRoleMapper.selectList(new LambdaQueryWrapper<UserRole>()
                .eq(UserRole::getTenantId, tenantId))) {
            if (ur.getRoleId() != null && validRoleIds.contains(ur.getRoleId())) {
                map.computeIfAbsent(ur.getUserId(), k -> new ArrayList<>()).add(ur.getRoleId());
            }
        }
        return map;
    }
}
