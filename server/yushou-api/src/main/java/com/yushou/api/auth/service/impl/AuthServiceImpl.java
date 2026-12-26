package com.yushou.api.auth.service.impl;
import com.yushou.api.auth.service.AuthService;
import com.yushou.api.auth.client.FeishuOAuthClient;
import com.yushou.api.auth.service.TokenService;

import com.yushou.api.framework.auth.AuthContext;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yushou.api.auth.dto.FeishuIdentity;
import com.yushou.api.auth.dto.FeishuLoginRequest;
import com.yushou.api.auth.dto.LoginResponse;
import com.yushou.api.auth.dto.MeResponse;
import com.yushou.api.auth.dto.ReauthAuthorizeResponse;
import com.yushou.api.auth.dto.ReauthRequest;
import com.yushou.api.auth.dto.ReauthResponse;
import com.yushou.api.auth.dto.RefreshContext;
import com.yushou.api.auth.dto.RefreshRequest;
import com.yushou.api.auth.dto.SessionSnapshot;
import com.yushou.api.auth.dto.TokenBundle;
import com.yushou.api.auth.dto.TokenResponse;
import com.yushou.api.auth.dto.UserProfile;
import com.yushou.api.auth.service.FeishuAuthService;
import com.yushou.api.auth.support.ProvisionRequestStore;
import com.yushou.api.auth.support.ReauthFlow;
import com.yushou.model.entity.Department;
import com.yushou.model.entity.Tenant;
import com.yushou.model.entity.UserIdentity;
import com.yushou.mapper.DepartmentMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.api.framework.auth.AuthProperties;
import com.yushou.model.entity.AppUser;
import com.yushou.mapper.AppUserMapper;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 第五章 认证与用户会话：5.1 登录、5.2 刷新、5.3 登出、5.4 当前用户、5.5 二次验证。
 */
@Slf4j
@Service
public class AuthServiceImpl implements AuthService {

    private static final String PROVIDER_FEISHU = "FEISHU";
    private static final String TIP_ACCOUNT_UNAVAILABLE = "账号未开通或已停用，请联系管理员";
    private static final String TIP_PROVISION_REQUESTED = "账号未开通或已停用，已提交开通申请，请联系管理员";

    private final ProvisionRequestStore provisionRequestStore;
    private final AppUserMapper appUserMapper;
    private final TenantMapper tenantMapper;
    private final DepartmentMapper departmentMapper;
    private final RoleMapper roleMapper;
    private final UserIdentityMapper identityMapper;
    private final FeishuOAuthClient feishuOAuthClient;
    private final TokenService tokenService;
    private final AuthProperties props;
    private final StringRedisTemplate redisTemplate;
    private final FeishuAuthService feishuAuthService;

    public AuthServiceImpl(ProvisionRequestStore provisionRequestStore,
                       AppUserMapper appUserMapper,
                       TenantMapper tenantMapper,
                       DepartmentMapper departmentMapper,
                       RoleMapper roleMapper,
                       UserIdentityMapper identityMapper,
                       FeishuOAuthClient feishuOAuthClient,
                       TokenService tokenService,
                       AuthProperties props,
                       StringRedisTemplate redisTemplate,
                       FeishuAuthService feishuAuthService) {
        this.provisionRequestStore = provisionRequestStore;
        this.appUserMapper = appUserMapper;
        this.tenantMapper = tenantMapper;
        this.departmentMapper = departmentMapper;
        this.roleMapper = roleMapper;
        this.identityMapper = identityMapper;
        this.feishuOAuthClient = feishuOAuthClient;
        this.tokenService = tokenService;
        this.props = props;
        this.redisTemplate = redisTemplate;
        this.feishuAuthService = feishuAuthService;
    }

    /** 5.1 飞书登录 */
    @Override
    public LoginResponse login(FeishuLoginRequest request) {
        FeishuIdentity identity = feishuOAuthClient.exchangeCode(request.code().trim(), request.redirectUri().trim());
        // 诊断日志：仅记录身份定位所需字段，不打印 code / accessToken / secret
        log.info("feishu login attempt: tenantKey={}, openId={}, unionId={}, email={}, name={}",
                identity.tenantKey(), identity.openId(), identity.unionId(),
                maskEmail(identity.email()), identity.name());
        if (!StringUtils.hasText(identity.openId()) || !StringUtils.hasText(identity.tenantKey())) {
            throw new BizException(ErrorCode.FEISHU_AUTH_FAILED, "feishu identity incomplete");
        }
        Tenant tenant = tenantMapper.selectOne(new LambdaQueryWrapper<Tenant>()
                .eq(Tenant::getFeishuTenantKey, identity.tenantKey())
                .last("LIMIT 1"));
        if (tenant == null) {
            log.warn("feishu login tenant not provisioned: tenantKey={}, openId={}", identity.tenantKey(), identity.openId());
            throw new BizException(ErrorCode.SESSION_EXPIRED, "tenant not provisioned for feishu tenant", TIP_ACCOUNT_UNAVAILABLE);
        }
        if (!"ACTIVE".equals(tenant.getStatus())) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "tenant status is " + tenant.getStatus(), "当前企业已停用或已注销，请联系管理员。");
        }
        log.info("feishu login tenant resolved: tenantId={}, tenantName={}", tenant.getId(), tenant.getName());

        UserIdentity bound = findIdentity(tenant.getId(), identity.openId());
        AppUser user = null;
        if (bound != null) {
            log.info("feishu login identity matched by openId: tenantId={}, userId={}", tenant.getId(), bound.getUserId());
            user = findUser(tenant.getId(), bound.getUserId());
        } else if (StringUtils.hasText(identity.email())) {
            user = appUserMapper.selectOne(new LambdaQueryWrapper<AppUser>()
                    .eq(AppUser::getTenantId, tenant.getId())
                    .eq(AppUser::getEmail, identity.email())
                    .isNull(AppUser::getDeletedAt)
                    .last("LIMIT 1"));
            if (user != null) {
                UserIdentity created = new UserIdentity();
                created.setId(SnowflakeIdGenerator.nextId());
                created.setTenantId(tenant.getId());
                created.setUserId(user.getId());
                created.setProvider(PROVIDER_FEISHU);
                created.setOpenId(identity.openId());
                created.setUnionId(identity.unionId() == null ? "" : identity.unionId());
                identityMapper.insert(created);
                bound = created;
                log.info("feishu login identity rebound by email: tenantId={}, userId={}, openId={}",
                        tenant.getId(), user.getId(), identity.openId());
            } else {
                log.warn("feishu login email not bound to any app_user: tenantId={}, email={}",
                        tenant.getId(), maskEmail(identity.email()));
            }
        } else {
            log.warn("feishu login identity not found by openId and email is empty: tenantId={}, openId={}",
                    tenant.getId(), identity.openId());
        }
        if (user == null) {
            // 扫码认领（V1.2）：暂存真实 openId 供管理员后台一键批准，避免运维翻日志抄 openId
            provisionRequestStore.submit(tenant.getId(), identity.tenantKey(), identity);
            log.warn("feishu login rejected: provision request submitted, tenantId={}, openId={}, email={}",
                    tenant.getId(), identity.openId(), maskEmail(identity.email()));
            throw new BizException(ErrorCode.SESSION_EXPIRED, "user not provisioned in platform", TIP_PROVISION_REQUESTED);
        }
        if (!"ACTIVE".equals(user.getStatus())) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "user status is " + user.getStatus(), TIP_ACCOUNT_UNAVAILABLE);
        }
        if (bound != null && StringUtils.hasText(identity.unionId()) && !identity.unionId().equals(bound.getUnionId())) {
            bound.setUnionId(identity.unionId());
            identityMapper.updateById(bound);
        }
        appUserMapper.touchLastLogin(tenant.getId(), user.getId());

        List<String> roles = nullToEmptyList(roleMapper.selectRoleCodes(tenant.getId(), user.getId()));
        List<String> permissions = nullToEmptyList(roleMapper.selectPermissionCodes(tenant.getId(), user.getId()));
        int sessionVersion = sessionVersion(user);
        TokenBundle bundle = tokenService.createSession(user.getId(), tenant.getId(),
                user.getDeptId() == null ? "" : String.valueOf(user.getDeptId()), roles, sessionVersion);
        UserProfile profile = buildProfile(user, tenant, roles, permissions);
        return new LoginResponse(bundle.accessToken(), bundle.refreshToken(), "Bearer",
                bundle.expiresIn(), bundle.refreshExpiresIn(), profile);
    }

    /** 5.2 刷新令牌（旧 refreshToken 立即失效） */
    @Override
    public TokenResponse refresh(RefreshRequest request) {
        RefreshContext ctx = tokenService.consumeRefresh(request.refreshToken());
        AppUser user = findUser(ctx.tenantId(), ctx.userId());
        if (user == null || !"ACTIVE".equals(user.getStatus())) {
            tokenService.revokeSession(ctx.sessionId());
            throw new BizException(ErrorCode.SESSION_EXPIRED, "user disabled or not found", TIP_ACCOUNT_UNAVAILABLE);
        }
        int currentVersion = sessionVersion(user);
        if (currentVersion != ctx.sessionVersion()) {
            tokenService.revokeSession(ctx.sessionId());
            throw new BizException(ErrorCode.SESSION_EXPIRED, "session version changed");
        }
        Tenant tenant = tenantMapper.selectById(ctx.tenantId());
        if (tenant == null || !"ACTIVE".equals(tenant.getStatus())) {
            tokenService.revokeSession(ctx.sessionId());
            throw new BizException(ErrorCode.SESSION_EXPIRED, "tenant not active", "当前企业已停用或已注销，请联系管理员。");
        }
        List<String> roles = nullToEmptyList(roleMapper.selectRoleCodes(tenant.getId(), user.getId()));
        TokenBundle bundle = tokenService.rotateSession(ctx,
                user.getDeptId() == null ? "" : String.valueOf(user.getDeptId()), roles, currentVersion);
        return new TokenResponse(bundle.accessToken(), bundle.refreshToken(), "Bearer",
                bundle.expiresIn(), bundle.refreshExpiresIn(), null);
    }

    /** 5.3 退出登录 */
    @Override
    public Map<String, Object> logout(String refreshToken) {
        UserPrincipal user = requireUser();
        tokenService.logout(user, refreshToken);
        return Map.of();
    }

    /** 5.4 当前用户 */
    @Override
    public MeResponse me() {
        UserPrincipal loginUser = requireUser();
        long tenantId = parseId(loginUser.tenantId(), "tenantId");
        long userId = parseId(loginUser.userId(), "userId");
        AppUser user = findUser(tenantId, userId);
        if (user == null) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "current user not found");
        }
        Tenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "tenant not found");
        }
        List<String> roles = nullToEmptyList(roleMapper.selectRoleCodes(tenantId, userId));
        List<String> permissions = nullToEmptyList(roleMapper.selectPermissionCodes(tenantId, userId));
        UserProfile profile = buildProfile(user, tenant, roles, permissions);

        SessionSnapshot snapshot = tokenService.sessionSnapshot(loginUser.jti(), sessionVersion(user), loginUser.tokenExpiresAt());
        String loginAt = snapshot.loginAtMillis() > 0
                ? TimeFormat.gmt(OffsetDateTime.ofInstant(Instant.ofEpochMilli(snapshot.loginAtMillis()), ZoneOffset.UTC))
                : "";
        String expiresAt = loginUser.tokenExpiresAt() > 0
                ? TimeFormat.gmt(OffsetDateTime.ofInstant(Instant.ofEpochSecond(loginUser.tokenExpiresAt()), ZoneOffset.UTC))
                : "";
        return new MeResponse(profile,
                new MeResponse.TenantInfo(String.valueOf(tenant.getId()), nullToEmpty(tenant.getName()), nullToEmpty(tenant.getStatus())),
                new MeResponse.SessionInfo(loginAt, expiresAt, sessionVersion(user)));
    }

    /** 5.5 高危操作二次验证：校验飞书新授权码归属当前用户后签发一次性短时令牌 */
    @Override
    public ReauthResponse reauth(ReauthRequest request) {
        UserPrincipal loginUser = requireUser();
        long tenantId = parseId(loginUser.tenantId(), "tenantId");
        long userId = parseId(loginUser.userId(), "userId");
        return issueReauthForCode(tenantId, userId, request.code());
    }

    /**
     * 5.5 二次验证授权入口：真实模式生成一次性 state 并返回飞书授权地址（弹窗打开），
     * 授权回调校验身份后签发令牌；mock 模式跳过飞书直接签发令牌。
     */
    @Override
    public ReauthAuthorizeResponse authorizeReauth() {
        UserPrincipal loginUser = requireUser();
        long tenantId = parseId(loginUser.tenantId(), "tenantId");
        long userId = parseId(loginUser.userId(), "userId");
        int ttlSeconds = (int) props.getReauthTokenTtlSeconds();
        if (props.isMockEnabled()) {
            return new ReauthAuthorizeResponse(null, tokenService.issueReauthToken(userId), ttlSeconds);
        }
        String state = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(ReauthFlow.STATE_PREFIX + state,
                ReauthFlow.encode(tenantId, userId), ReauthFlow.STATE_TTL);
        log.info("feishu reauth authorize issued: tenantId={}, userId={}", tenantId, userId);
        return new ReauthAuthorizeResponse(feishuAuthService.buildAuthorizeUrl(state), null, ttlSeconds);
    }

    /** 5.5 弹窗授权回调：state 已绑定发起人，这里只校验授权码身份是否归属该用户并签发令牌。 */
    @Override
    public ReauthResponse confirmFeishuReauth(long tenantId, long userId, String code) {
        return issueReauthForCode(tenantId, userId, code);
    }

    private ReauthResponse issueReauthForCode(long tenantId, long userId, String code) {
        if (!props.isMockEnabled()) {
            FeishuIdentity identity = feishuOAuthClient.exchangeCode(code.trim(), props.getFeishu().getRedirectUri());
            List<UserIdentity> identities = identityMapper.selectList(new LambdaQueryWrapper<UserIdentity>()
                    .eq(UserIdentity::getTenantId, tenantId)
                    .eq(UserIdentity::getUserId, userId)
                    .eq(UserIdentity::getProvider, PROVIDER_FEISHU));
            boolean matched = identities.stream().anyMatch(i -> identity.openId().equals(i.getOpenId()));
            if (!matched) {
                throw new BizException(ErrorCode.FEISHU_AUTH_FAILED, "feishu identity does not match current user");
            }
        }
        String token = tokenService.issueReauthToken(userId);
        return new ReauthResponse(token, (int) props.getReauthTokenTtlSeconds());
    }

    /**
     * JWT 过滤器调用：按当前数据库状态校验会话是否仍有效（状态、会话版本、租户状态），返回最新用户。
     */
    @Override
    public AppUser validateSession(String userIdRaw, String tenantIdRaw, int tokenSessionVersion) {
        long userId = parseId(userIdRaw, "userId");
        long tenantId = parseId(tenantIdRaw, "tenantId");
        AppUser user = findUser(tenantId, userId);
        if (user == null) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "session user not found");
        }
        if (!"ACTIVE".equals(user.getStatus())) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "user status is " + user.getStatus(), TIP_ACCOUNT_UNAVAILABLE);
        }
        if (sessionVersion(user) != tokenSessionVersion) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "session version changed");
        }
        Tenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null || !"ACTIVE".equals(tenant.getStatus())) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "tenant not active", "当前企业已停用或已注销，请联系管理员。");
        }
        return user;
    }

    /** 供后续管理接口查询权限用/内部复用 */
    @Override
    public List<String> permissionsOf(long tenantId, long userId) {
        return nullToEmptyList(roleMapper.selectPermissionCodes(tenantId, userId));
    }

    private UserIdentity findIdentity(long tenantId, String openId) {
        return identityMapper.selectOne(new LambdaQueryWrapper<UserIdentity>()
                .eq(UserIdentity::getTenantId, tenantId)
                .eq(UserIdentity::getProvider, PROVIDER_FEISHU)
                .eq(UserIdentity::getOpenId, openId)
                .last("LIMIT 1"));
    }

    private AppUser findUser(long tenantId, long userId) {
        return appUserMapper.selectOne(new LambdaQueryWrapper<AppUser>()
                .eq(AppUser::getId, userId)
                .eq(AppUser::getTenantId, tenantId)
                .isNull(AppUser::getDeletedAt)
                .last("LIMIT 1"));
    }

    private UserProfile buildProfile(AppUser user, Tenant tenant, List<String> roles, List<String> permissions) {
        String deptName = "";
        if (user.getDeptId() != null) {
            Department dept = departmentMapper.selectById(user.getDeptId());
            if (dept != null && user.getTenantId().equals(dept.getTenantId())) {
                deptName = nullToEmpty(dept.getName());
            }
        }
        return new UserProfile(
                String.valueOf(user.getId()),
                nullToEmpty(user.getName()),
                nullToEmpty(user.getAvatarUrl()),
                nullToEmpty(user.getEmail()),
                String.valueOf(tenant.getId()),
                nullToEmpty(tenant.getName()),
                user.getDeptId() == null ? "" : String.valueOf(user.getDeptId()),
                deptName,
                roles,
                permissions,
                sessionVersion(user));
    }

    private int sessionVersion(AppUser user) {
        return user.getSessionVersion() == null ? 0 : user.getSessionVersion();
    }

    private UserPrincipal requireUser() {
        UserPrincipal user = AuthContext.get();
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED);
        }
        return user;
    }

    private long parseId(String raw, String field) {
        try {
            return Long.parseLong(raw);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "invalid principal: " + field);
        }
    }

    private List<String> nullToEmptyList(List<String> list) {
        return list == null ? List.of() : list;
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 日志脱敏：保留邮箱首字符与域名，空值显式标记 */
    private String maskEmail(String email) {
        if (!StringUtils.hasText(email)) {
            return "<empty>";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "<invalid>";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
