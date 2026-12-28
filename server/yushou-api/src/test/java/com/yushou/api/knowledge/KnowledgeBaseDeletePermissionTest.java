package com.yushou.api.knowledge;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.impl.KbAccessServiceImpl;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.KnowledgeBaseAclMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.model.entity.KnowledgeBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 7.5 删除知识库权限：创建人本人、知识库管理员（KB_ADMIN / kb:manage）、管理者（EXECUTIVE）、平台管理员（PLATFORM_ADMIN）可删除。
 */
class KnowledgeBaseDeletePermissionTest {

    private static final long TENANT_ID = 1938471029384760000L;
    private static final long OWNER_ID = 1938471029384761001L;
    private static final long OTHER_USER_ID = 1938471029384761002L;
    private static final long KB_ID = 395061770055716864L;

    private RoleMapper roleMapper;
    private KbAccessServiceImpl access;
    private KnowledgeBase kb;

    @BeforeEach
    void setUp() {
        roleMapper = mock(RoleMapper.class);
        access = new KbAccessServiceImpl(roleMapper, mock(KnowledgeBaseMapper.class),
                mock(KnowledgeBaseAclMapper.class), mock(AppUserMapper.class));
        kb = new KnowledgeBase();
        kb.setId(KB_ID);
        kb.setTenantId(TENANT_ID);
        kb.setOwnerId(OWNER_ID);
    }

    private UserPrincipal user(long userId, Set<String> roles) {
        return new UserPrincipal(String.valueOf(userId), String.valueOf(TENANT_ID), "", "测试用户", "",
                roles, Set.of(), 1);
    }

    @Test
    void ownerCanDeleteWithoutKbManagePermission() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OWNER_ID)).thenReturn(List.of("kb:read"));

        assertThatCode(() -> access.requireDelete(kb, user(OWNER_ID, Set.of("EMPLOYEE"))))
                .doesNotThrowAnyException();
    }

    @Test
    void kbAdminRoleCanDelete() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read"));

        assertThatCode(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("KB_ADMIN"))))
                .doesNotThrowAnyException();
    }

    @Test
    void kbManagePermissionCanDelete() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read", "kb:manage"));

        assertThatCode(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE"))))
                .doesNotThrowAnyException();
    }

    @Test
    void executiveCanDelete() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read"));

        assertThatCode(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("EXECUTIVE"))))
                .doesNotThrowAnyException();
    }

    @Test
    void platformAdminCanDelete() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of());

        assertThatCode(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("PLATFORM_ADMIN"))))
                .doesNotThrowAnyException();
    }

    @Test
    void ordinaryEmployeeCannotDeleteOthersKb() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read"));

        assertThatThrownBy(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0302"));
    }
}
