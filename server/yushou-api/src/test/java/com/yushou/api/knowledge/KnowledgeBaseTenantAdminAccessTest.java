package com.yushou.api.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.admin.support.ReauthGuard;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.service.impl.KbAccessServiceImpl;
import com.yushou.api.knowledge.service.impl.KnowledgeBaseServiceImpl;
import com.yushou.api.knowledge.service.KbIndexService;
import com.yushou.api.support.RoleBasedDataScope;
import com.yushou.common.api.PageResult;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.AuditLogMapper;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseAclMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.KnowledgeBaseReindexJobMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.api.knowledge.dto.KnowledgeBaseView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 租户级知识库管理员（数据范围 ALL 且持有 kb:manage，如知识库管理员/管理者/平台管理员）：
 * 所属租户内全部用户的知识库可见可管；普通员工仍按 owner/ACL 判定；
 * 列表查询按租户全量口径（仍受 tenantId 隔离）。
 */
class KnowledgeBaseTenantAdminAccessTest {

    private static final long TENANT_ID = 1938471029384760000L;
    private static final long OWNER_ID = 1938471029384761001L;
    private static final long OTHER_USER_ID = 1938471029384761002L;
    private static final long KB_ID = 395061770055716864L;

    private RoleMapper roleMapper;
    private KnowledgeBaseAclMapper aclMapper;
    private KnowledgeBaseMapper kbMapper;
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
    void tenantKbAdminCanReadOthersRestrictedKnowledgeBase() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read", "kb:manage"));

        assertThat(access.canRead(kb, user(OTHER_USER_ID, Set.of("KB_ADMIN")))).isTrue();
        assertThat(access.canRead(kb, user(OTHER_USER_ID, Set.of("EXECUTIVE")))).isTrue();
        assertThat(access.canRead(kb, user(OTHER_USER_ID, Set.of("PLATFORM_ADMIN")))).isTrue();
        assertThat(access.isTenantKbAdmin(user(OTHER_USER_ID, Set.of("KB_ADMIN")))).isTrue();
        assertThat(access.isTenantKbAdmin(user(OTHER_USER_ID, Set.of("EXECUTIVE")))).isTrue();
        assertThat(access.isTenantKbAdmin(user(OTHER_USER_ID, Set.of("PLATFORM_ADMIN")))).isTrue();
    }

    @Test
    void allScopeWithoutKbManageIsNotTenantKbAdmin() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("admin:audit:read", "audit:export"));

        assertThat(access.isTenantKbAdmin(user(OTHER_USER_ID, Set.of("SECURITY_AUDITOR")))).isFalse();
        assertThat(access.canRead(kb, user(OTHER_USER_ID, Set.of("SECURITY_AUDITOR")))).isFalse();
    }

    @Test
    void kbManageWithSelfScopeIsNotTenantKbAdmin() {
        // 员工数据范围 SELF：即使持有 kb:manage 也不是租户级知识库管理员，不能看到他人受限知识库
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read", "kb:manage"));

        assertThat(access.isTenantKbAdmin(user(OTHER_USER_ID, Set.of("EMPLOYEE")))).isFalse();
        assertThat(access.canRead(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE")))).isFalse();
    }

    @Test
    void ordinaryEmployeeCannotReadOthersRestrictedKnowledgeBase() {
        when(roleMapper.selectPermissionCodes(TENANT_ID, OTHER_USER_ID)).thenReturn(List.of("kb:read"));

        assertThat(access.canRead(kb, user(OTHER_USER_ID, Set.of("EMPLOYEE")))).isFalse();
        assertThat(access.isTenantKbAdmin(user(OTHER_USER_ID, Set.of("EMPLOYEE")))).isFalse();
        assertThat(access.isTenantKbAdmin(null)).isFalse();
    }

    @Test
    void ownerStillCanReadOwnKnowledgeBase() {
        assertThat(access.canRead(kb, user(OWNER_ID, Set.of("EMPLOYEE")))).isTrue();
    }

    @Test
    void listUsesTenantWideQueryForTenantKbAdmin() {
        KbAccessService mockAccess = mock(KbAccessService.class);
        KnowledgeBaseServiceImpl service = newService(mockAccess);
        UserPrincipal executive = user(OTHER_USER_ID, Set.of("EXECUTIVE"));
        when(mockAccess.requireUser()).thenReturn(executive);
        when(mockAccess.isTenantKbAdmin(executive)).thenReturn(true);
        when(kbMapper.countTenantAll(TENANT_ID, null, null, null)).thenReturn(0L);

        PageResult<KnowledgeBaseView> page = service.list(null, null, null, 1, 20, null, null);

        assertThat(page.getTotal()).isZero();
        verify(kbMapper).countTenantAll(TENANT_ID, null, null, null);
        verify(kbMapper, never()).countVisible(anyLong(), anyLong(), anyString(), any(), any(),
                any(), any(), any());
    }

    private KnowledgeBaseServiceImpl newService(KbAccessService kbAccessService) {
        kbMapper = mock(KnowledgeBaseMapper.class);
        return new KnowledgeBaseServiceImpl(kbAccessService, kbMapper, aclMapper,
                mock(KnowledgeBaseDocumentMapper.class), mock(DocumentMapper.class),
                mock(DocumentChunkMapper.class), mock(KnowledgeBaseReindexJobMapper.class),
                mock(TaskMapper.class), mock(AuditLogMapper.class), mock(KbIndexService.class),
                mock(ReauthGuard.class), new ObjectMapper(),
                mock(com.yushou.api.document.service.DocAccessService.class),
                mock(com.yushou.api.knowledge.service.EmbeddingService.class));
    }
}
