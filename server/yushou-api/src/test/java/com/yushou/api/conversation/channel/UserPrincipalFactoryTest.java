package com.yushou.api.conversation.channel;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.model.entity.AppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserPrincipalFactoryTest {

    private AppUserMapper appUserMapper;
    private RoleMapper roleMapper;
    private UserPrincipalFactory factory;

    @BeforeEach
    void setUp() {
        appUserMapper = mock(AppUserMapper.class);
        roleMapper = mock(RoleMapper.class);
        factory = new UserPrincipalFactory(appUserMapper, roleMapper);
    }

    private static AppUser user(long tenantId, String status) {
        AppUser u = new AppUser();
        u.setId(11L);
        u.setTenantId(tenantId);
        u.setDeptId(5L);
        u.setName("张三");
        u.setEmail("zhangsan@example.com");
        u.setStatus(status);
        u.setSessionVersion(3);
        return u;
    }

    @Test
    void activeUserBuildsPrincipal() {
        when(appUserMapper.selectById(11L)).thenReturn(user(1L, "ACTIVE"));
        when(roleMapper.selectRoleCodes(1L, 11L)).thenReturn(List.of("EMPLOYEE"));
        when(roleMapper.selectPermissionCodes(1L, 11L)).thenReturn(List.of("chat:use"));

        Optional<UserPrincipal> result = factory.findActive(1L, 11L);

        assertThat(result).isPresent();
        UserPrincipal p = result.get();
        assertThat(p.userId()).isEqualTo("11");
        assertThat(p.tenantId()).isEqualTo("1");
        assertThat(p.deptId()).isEqualTo("5");
        assertThat(p.name()).isEqualTo("张三");
        assertThat(p.email()).isEqualTo("zhangsan@example.com");
        assertThat(p.roles()).containsExactly("EMPLOYEE");
        assertThat(p.permissions()).containsExactly("chat:use");
        assertThat(p.sessionVersion()).isEqualTo(3);
    }

    @Test
    void disabledOrLeftUserReturnsEmpty() {
        when(appUserMapper.selectById(11L)).thenReturn(user(1L, "DISABLED"));
        assertThat(factory.findActive(1L, 11L)).isEmpty();

        when(appUserMapper.selectById(11L)).thenReturn(user(1L, "LEFT"));
        assertThat(factory.findActive(1L, 11L)).isEmpty();
        verifyNoInteractions(roleMapper);
    }

    @Test
    void missingUserReturnsEmpty() {
        when(appUserMapper.selectById(11L)).thenReturn(null);
        assertThat(factory.findActive(1L, 11L)).isEmpty();
        verifyNoInteractions(roleMapper);
    }

    @Test
    void tenantMismatchReturnsEmpty() {
        when(appUserMapper.selectById(11L)).thenReturn(user(2L, "ACTIVE"));
        assertThat(factory.findActive(1L, 11L)).isEmpty();
        verifyNoInteractions(roleMapper);
    }

    @Test
    void nullSessionVersionAndDeptDefaultToZeroAndEmpty() {
        AppUser u = user(1L, "ACTIVE");
        u.setDeptId(null);
        u.setSessionVersion(null);
        u.setName(null);
        u.setEmail(null);
        when(appUserMapper.selectById(11L)).thenReturn(u);
        when(roleMapper.selectRoleCodes(1L, 11L)).thenReturn(null);
        when(roleMapper.selectPermissionCodes(1L, 11L)).thenReturn(null);

        Optional<UserPrincipal> result = factory.findActive(1L, 11L);

        assertThat(result).isPresent();
        UserPrincipal p = result.get();
        assertThat(p.deptId()).isEmpty();
        assertThat(p.sessionVersion()).isZero();
        assertThat(p.name()).isEmpty();
        assertThat(p.email()).isEmpty();
        assertThat(p.roles()).isEmpty();
        assertThat(p.permissions()).isEmpty();
    }
}
