package com.yushou.api.knowledge;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.impl.KbAccessServiceImpl;
import com.yushou.api.support.RoleBasedDataScope;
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
 * 7.5 删除知识库权限：创建人本人，或持有 kb:manage 且在可见范围内（本人/ACL/公开）；
 * 租户级知识库管理员（数据范围 ALL + kb:manage）天然可见租户内全部知识库。
 * 7.4/7.7/7.8/7.9 管理操作同口径：不可见返回 A0302，无 kb:manage 返回 A0301。
 */
class KnowledgeBaseDeletePermissionTest {

    private static final long TENANT_ID = 1938471029384760000L;
    private static final long OWNER_ID = 1938471029384761001L;
    private static final long OTHER_USER_ID = 1938471029384761002L;
    private static final long KB_ID = 395061770055716864L;

    private RoleMapper roleMapper;
    private KnowledgeBaseAclMapper aclMapper;
    private KbAccessServiceImpl access;
    private KnowledgeBase kb;

    @BeforeEach
    void setUp() {
        roleMapper = mock(RoleMapper.class);
        aclMapper = mock(KnowledgeBaseAclMapper.class);
        access = new KbAccessServiceImpl(roleMapper, mock(KnowledgeBaseMapper.class), aclMapper,
                mock(AppUserMapper.class), new RoleBasedDataScope());
        kb = new KnowledgeBase();
        kb.setId(KB_ID);
        kb.setTenantId(TENANT_ID);
        kb.setOwnerId(OWNER_ID);
        kb.setAclScope("USER");
        when(aclMapper.selectByKb(TENANT_ID, KB_ID)).thenReturn(List.of());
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
    void tenantKbAdminCanDeleteOthersKnowledgeBase() {
        // 知识库管理员：数据范围 ALL + kb:manage -> 租户级知识库管理员，可见可删
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read", "kb:manage"));

        assertThatCode(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("KB_ADMIN"))))
                .doesNotThrowAnyException();
    }

    @Test
    void executiveWithAllScopeCanDeleteOthersKnowledgeBase() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read", "kb:manage"));

        assertThatCode(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("EXECUTIVE"))))
                .doesNotThrowAnyException();
    }

    @Test
    void kbManageOutsideVisibleScopeCannotDeleteOthersKnowledgeBase() {
        // 员工数据范围 SELF（role.data_scope），即使持有 kb:manage，对他人 USER 范围知识库不可见 -> A0302
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read", "kb:manage"));

        assertThatThrownBy(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0302"));
    }

    @Test
    void kbManageCanDeletePublicKnowledgeBaseInVisibleScope() {
        kb.setAclScope("ALL");
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read", "kb:manage"));

        assertThatCode(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE"))))
                .doesNotThrowAnyException();
    }

    @Test
    void ordinaryEmployeeCannotDeleteOthersKb() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read"));

        assertThatThrownBy(() -> access.requireDelete(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0302"));
    }

    @Test
    void manageRequiresPermissionAndVisibilityScope() {
        // 非 owner 且无 kb:manage -> A0301
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read"));
        assertThatThrownBy(() -> access.requireManage(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0301"));

        // 有 kb:manage 但知识库不在可见范围（本人/ACL/公开） -> A0302
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read", "kb:manage"));
        assertThatThrownBy(() -> access.requireManage(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0302"));

        // 有 kb:manage 且在可见范围（公开） -> 放行
        kb.setAclScope("ALL");
        assertThatCode(() -> access.requireManage(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE"))))
                .doesNotThrowAnyException();

        // owner 无需 kb:manage
        kb.setAclScope("USER");
        when(roleMapper.selectPermissionCodes(TENANT_ID, OWNER_ID)).thenReturn(List.of("kb:read"));
        assertThatCode(() -> access.requireManage(kb, user(OWNER_ID, Set.of("EMPLOYEE"))))
                .doesNotThrowAnyException();
    }
}
