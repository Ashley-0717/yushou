package com.yushou.api.auth;

import com.yushou.api.auth.client.FeishuOAuthClient;
import com.yushou.api.auth.dto.MeResponse;
import com.yushou.api.auth.dto.SessionSnapshot;
import com.yushou.api.auth.service.FeishuAuthService;
import com.yushou.api.auth.service.TokenService;
import com.yushou.api.auth.service.impl.AuthServiceImpl;
import com.yushou.api.auth.support.ProvisionRequestStore;
import com.yushou.api.auth.support.UserProfileAssembler;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.AuthProperties;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.support.AvatarUrlSigner;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.DepartmentMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Tenant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 5.4 /auth/me 的 avatarUrl 组装（5.9 方案 A 签名地址）与历史外链兼容。 */
class AuthServiceImplMeProfileTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 1001L;
    private static final Pattern URL_PATTERN =
            Pattern.compile("^/api/users/(\\d+)/avatar\\?file=(\\d+)&expires=(\\d+)&signature=([0-9a-f]{64})$");

    private AppUserMapper appUserMapper;
    private TenantMapper tenantMapper;
    private RoleMapper roleMapper;
    private TokenService tokenService;
    private AvatarUrlSigner signer;
    private AuthServiceImpl service;

    @BeforeEach
    void setUp() {
        appUserMapper = mock(AppUserMapper.class);
        tenantMapper = mock(TenantMapper.class);
        roleMapper = mock(RoleMapper.class);
        tokenService = mock(TokenService.class);
        StorageProperties storageProperties = new StorageProperties();
        storageProperties.setSignSecret("unit-test-avatar-secret");
        signer = new AvatarUrlSigner(storageProperties);
        UserProfileAssembler assembler = new UserProfileAssembler(mock(DepartmentMapper.class), signer);
        service = new AuthServiceImpl(mock(ProvisionRequestStore.class), appUserMapper, tenantMapper,
                roleMapper, mock(UserIdentityMapper.class), mock(FeishuOAuthClient.class), tokenService,
                new AuthProperties(), mock(StringRedisTemplate.class), mock(FeishuAuthService.class), assembler);

        Tenant tenant = new Tenant();
        tenant.setId(TENANT_ID);
        tenant.setName("示例科技有限公司");
        tenant.setStatus("ACTIVE");
        when(tenantMapper.selectById(TENANT_ID)).thenReturn(tenant);
        when(roleMapper.selectRoleCodes(TENANT_ID, USER_ID)).thenReturn(List.of("EMPLOYEE"));
        when(roleMapper.selectPermissionCodes(TENANT_ID, USER_ID)).thenReturn(List.of("schedule:read"));
        when(tokenService.sessionSnapshot(anyString(), anyInt(), anyLong()))
                .thenReturn(new SessionSnapshot(1767225600000L, 0L, 3));

        AuthContext.set(new UserPrincipal(String.valueOf(USER_ID), String.valueOf(TENANT_ID), "",
                "林晓彤", "linxiaotong@example.com", Set.of("EMPLOYEE"), Set.of("schedule:read"),
                3, "jti-1", 1798520000L));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private AppUser user(String avatarUrl) {
        AppUser user = new AppUser();
        user.setId(USER_ID);
        user.setTenantId(TENANT_ID);
        user.setName("林晓彤");
        user.setEmail("linxiaotong@example.com");
        user.setAvatarUrl(avatarUrl);
        user.setStatus("ACTIVE");
        user.setSessionVersion(3);
        return user;
    }

    @Test
    void meReturnsSignedAvatarUrlWhenAvatarFileIdStored() {
        when(appUserMapper.selectOne(any())).thenReturn(user("9001"));

        MeResponse me = service.me();
        String avatarUrl = me.user().avatarUrl();

        Matcher m = URL_PATTERN.matcher(avatarUrl);
        assertThat(m.matches()).isTrue();
        assertThat(m.group(1)).isEqualTo(String.valueOf(USER_ID));
        assertThat(m.group(2)).isEqualTo("9001");
        assertThat(signer.verify(USER_ID, 9001L, Long.parseLong(m.group(3)), m.group(4))).isTrue();
        assertThat(me.session().sessionVersion()).isEqualTo(3);
    }

    @Test
    void meReturnsEmptyAvatarUrlWhenNotSetOrInvalid() {
        when(appUserMapper.selectOne(any())).thenReturn(user(""));
        assertThat(service.me().user().avatarUrl()).isEqualTo("");

        when(appUserMapper.selectOne(any())).thenReturn(user(null));
        assertThat(service.me().user().avatarUrl()).isEqualTo("");

        when(appUserMapper.selectOne(any())).thenReturn(user("not-a-file-id"));
        assertThat(service.me().user().avatarUrl()).isEqualTo("");
    }

    @Test
    void meKeepsLegacyExternalAvatarUrl() {
        when(appUserMapper.selectOne(any())).thenReturn(user("https://example.feishu.cn/avatar/demo.png"));
        assertThat(service.me().user().avatarUrl()).isEqualTo("https://example.feishu.cn/avatar/demo.png");
    }
}
