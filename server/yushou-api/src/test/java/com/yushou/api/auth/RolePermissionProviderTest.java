package com.yushou.api.auth;

import com.yushou.api.auth.provider.RolePermissionProvider;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.mapper.RoleMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RolePermissionProviderTest {

    private static UserPrincipal principal(String userId, String tenantId) {
        return new UserPrincipal(userId, tenantId, "", "", "", Set.of(), Set.of(), 1);
    }

    @Test
    void resolvesDistinctPermissionCodesFromRoleTable() {
        RoleMapper mapper = mock(RoleMapper.class);
        when(mapper.selectPermissionCodes(1938471029384750000L, 1938471029384751001L))
                .thenReturn(List.of("admin:tenant:read", "task:read", "task:read"));
        RolePermissionProvider provider = new RolePermissionProvider(mapper);

        Set<String> permissions = provider.permissionsOf(
                principal("1938471029384751001", "1938471029384750000"));

        assertThat(permissions).containsExactlyInAnyOrder("admin:tenant:read", "task:read");
    }

    @Test
    void nonNumericClaimsFailClosedWithoutTouchingDatabase() {
        RoleMapper mapper = mock(RoleMapper.class);
        RolePermissionProvider provider = new RolePermissionProvider(mapper);

        assertThat(provider.permissionsOf(principal("ou_old_union_id", "default"))).isEmpty();
        assertThat(provider.permissionsOf(principal("", "1938471029384750000"))).isEmpty();
        assertThat(provider.permissionsOf(principal("0", "0"))).isEmpty();
        assertThat(provider.permissionsOf(null)).isEmpty();
        verifyNoInteractions(mapper);
    }

    @Test
    void databaseFailureFailsClosedInsteadOfThrowing() {
        RoleMapper mapper = mock(RoleMapper.class);
        when(mapper.selectPermissionCodes(1938471029384750000L, 1938471029384751001L))
                .thenThrow(new IllegalStateException("postgres unavailable"));
        RolePermissionProvider provider = new RolePermissionProvider(mapper);

        assertThat(provider.permissionsOf(
                principal("1938471029384751001", "1938471029384750000"))).isEmpty();
    }

    @Test
    void emptyResultIsEmptySet() {
        RoleMapper mapper = mock(RoleMapper.class);
        when(mapper.selectPermissionCodes(1938471029384750000L, 1938471029384751001L))
                .thenReturn(List.of());
        RolePermissionProvider provider = new RolePermissionProvider(mapper);

        assertThat(provider.permissionsOf(
                principal("1938471029384751001", "1938471029384750000"))).isEmpty();
    }
}
