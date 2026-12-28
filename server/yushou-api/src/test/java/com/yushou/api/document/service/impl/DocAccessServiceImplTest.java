package com.yushou.api.document.service.impl;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.support.RoleBasedDataScope;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 文档数据权限：数据范围为全租户（role.data_scope=ALL）可访问租户内全部文档；本人文档始终可见；
 * 功能权限校验委托 KbAccessService.requirePermission，缺失返回 A0301。
 */
class DocAccessServiceImplTest {

    private static final long TENANT_ID = 100L;
    private static final long OWNER_ID = 200L;
    private static final long OTHER_ID = 201L;

    private KbAccessService kbAccess;
    private KnowledgeBaseDocumentMapper linkMapper;
    private KnowledgeBaseMapper kbMapper;
    private DocAccessServiceImpl access;
    private Document doc;

    @BeforeEach
    void setUp() {
        kbAccess = mock(KbAccessService.class);
        linkMapper = mock(KnowledgeBaseDocumentMapper.class);
        kbMapper = mock(KnowledgeBaseMapper.class);
        access = new DocAccessServiceImpl(kbAccess, new RoleBasedDataScope(), linkMapper, kbMapper);
        doc = new Document();
        doc.setId(9001L);
        doc.setTenantId(TENANT_ID);
        doc.setOwnerId(OWNER_ID);
        doc.setSensitivityLevel("L3");
        when(linkMapper.selectActiveKbIdsByDocument(TENANT_ID, 9001L)).thenReturn(List.of());
    }

    private UserPrincipal user(long userId, Set<String> roles) {
        return new UserPrincipal(String.valueOf(userId), String.valueOf(TENANT_ID), "300", "测试", "",
                roles, Set.of(), 1);
    }

    @Test
    void ownerCanAccessOwnDocumentAndReadablePasses() {
        UserPrincipal owner = user(OWNER_ID, Set.of("EMPLOYEE"));

        assertThat(access.canAccess(doc, owner)).isTrue();
        assertThatCode(() -> access.requireReadable(doc, owner)).doesNotThrowAnyException();
    }

    @Test
    void allScopeUserCanAccessOthersDocument() {
        UserPrincipal executive = user(OTHER_ID, Set.of("EXECUTIVE"));
        UserPrincipal kbAdmin = user(OTHER_ID, Set.of("KB_ADMIN"));

        assertThat(access.isTenantAdmin(executive)).isTrue();
        assertThat(access.canAccess(doc, executive)).isTrue();
        assertThat(access.canAccess(doc, kbAdmin)).isTrue();
        assertThatCode(() -> access.requireReadable(doc, executive)).doesNotThrowAnyException();
    }

    @Test
    void selfScopeUserCannotAccessOthersDocument() {
        UserPrincipal employee = user(OTHER_ID, Set.of("EMPLOYEE"));

        assertThat(access.isTenantAdmin(employee)).isFalse();
        assertThat(access.canAccess(doc, employee)).isFalse();
        assertThatThrownBy(() -> access.requireReadable(doc, employee))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0302"));
    }

    @Test
    void kbReaderCanAccessDocumentSharedViaVisibleKnowledgeBase() {
        UserPrincipal employee = user(OTHER_ID, Set.of("EMPLOYEE"));
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(7001L);
        kb.setTenantId(TENANT_ID);
        kb.setOwnerId(OWNER_ID);
        kb.setAclScope("ALL");
        kb.setSensitivityLevel("L2");
        when(linkMapper.selectActiveKbIdsByDocument(TENANT_ID, 9001L)).thenReturn(List.of(7001L));
        when(kbMapper.selectActive(7001L, TENANT_ID)).thenReturn(kb);
        when(kbAccess.hasPermission(employee, KbAccessService.PERM_READ)).thenReturn(true);
        when(kbAccess.canRead(kb, employee)).thenReturn(true);

        assertThat(access.canAccess(doc, employee)).isTrue();
        assertThatCode(() -> access.requireReadable(doc, employee)).doesNotThrowAnyException();
        // L3 文档经由共享知识库访问时需要脱敏
        assertThat(access.requiresSensitivityMask(doc, employee)).isTrue();
        // 所有者读取自己的 L3 文档不脱敏；其他访问者（含管理员）统一脱敏，与检索脱敏一致
        assertThat(access.requiresSensitivityMask(doc, user(OWNER_ID, Set.of("EMPLOYEE")))).isFalse();
        assertThat(access.requiresSensitivityMask(doc, user(OTHER_ID, Set.of("EXECUTIVE")))).isTrue();
    }

    @Test
    void kbReaderWithoutKbReadPermissionCannotAccessSharedDocument() {
        UserPrincipal employee = user(OTHER_ID, Set.of("EMPLOYEE"));
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(7001L);
        kb.setTenantId(TENANT_ID);
        when(linkMapper.selectActiveKbIdsByDocument(TENANT_ID, 9001L)).thenReturn(List.of(7001L));
        when(kbMapper.selectActive(7001L, TENANT_ID)).thenReturn(kb);
        when(kbAccess.hasPermission(employee, KbAccessService.PERM_READ)).thenReturn(false);

        assertThat(access.canAccess(doc, employee)).isFalse();
    }

    @Test
    void nullInputsAreDenied() {
        assertThat(access.isTenantAdmin(null)).isFalse();
        assertThat(access.canAccess(null, user(OWNER_ID, Set.of("EMPLOYEE")))).isFalse();
        assertThat(access.canAccess(doc, null)).isFalse();
    }

    @Test
    void requirePermissionDelegatesAndPropagatesForbidden() {
        UserPrincipal employee = user(OWNER_ID, Set.of("EMPLOYEE"));
        access.requirePermission(employee, "document:read");
        verify(kbAccess).requirePermission(employee, "document:read");

        doThrow(new BizException(ErrorCode.FORBIDDEN, "missing permission: document:process"))
                .when(kbAccess).requirePermission(any(), any());
        assertThatThrownBy(() -> access.requirePermission(employee, "document:process"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0301"));
    }
}
