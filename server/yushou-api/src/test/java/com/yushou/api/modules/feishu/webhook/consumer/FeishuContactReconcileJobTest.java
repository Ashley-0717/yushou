package com.yushou.api.modules.feishu.webhook.consumer;

import com.yushou.api.audit.service.AuditService;
import com.yushou.api.modules.feishu.port.FeishuContactPort;
import com.yushou.api.modules.feishu.port.FeishuContactPort.ContactUser;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.mapper.UserRoleMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.UserIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 16.1 通讯录每日全量对账单测：Redis 锁互斥、离职置 LEFT 并回收角色、停用置 DISABLED、缺失成员不误判、失败审计。
 */
class FeishuContactReconcileJobTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 200L;

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private FeishuContactPort feishuContactPort;
    private UserIdentityMapper userIdentityMapper;
    private AppUserMapper appUserMapper;
    private UserRoleMapper userRoleMapper;
    private AuditService auditService;
    private FeishuContactReconcileJob job;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(redisTemplate.delete(anyString())).thenReturn(true);
        feishuContactPort = mock(FeishuContactPort.class);
        userIdentityMapper = mock(UserIdentityMapper.class);
        appUserMapper = mock(AppUserMapper.class);
        userRoleMapper = mock(UserRoleMapper.class);
        auditService = mock(AuditService.class);
        job = new FeishuContactReconcileJob(redisTemplate, feishuContactPort, userIdentityMapper,
                appUserMapper, userRoleMapper, auditService);

        UserIdentity identity = new UserIdentity();
        identity.setId(1L);
        identity.setTenantId(TENANT_ID);
        identity.setUserId(USER_ID);
        identity.setProvider("FEISHU");
        identity.setOpenId("ou_1");
        when(userIdentityMapper.selectList(any())).thenReturn(List.of(identity));
        AppUser user = new AppUser();
        user.setId(USER_ID);
        user.setTenantId(TENANT_ID);
        user.setStatus("ACTIVE");
        when(appUserMapper.selectById(USER_ID)).thenReturn(user);
    }

    @Test
    void resignedContactMarksUserLeftRevokesRolesAndReleasesLock() {
        when(feishuContactPort.listDepartmentUsers("0", 50))
                .thenReturn(List.of(new ContactUser("u_1", "ou_1", "张三", "z***@example.com", "0", "总部", "RESIGNED")));
        when(appUserMapper.updateStatusAndBumpSession(TENANT_ID, USER_ID, "LEFT")).thenReturn(1);

        job.reconcile();

        verify(valueOps).setIfAbsent(eq(FeishuContactReconcileJob.LOCK_KEY), anyString(), eq(Duration.ofMinutes(30)));
        verify(appUserMapper).updateStatusAndBumpSession(TENANT_ID, USER_ID, "LEFT");
        verify(userRoleMapper).delete(any());
        verify(auditService).recordOutcome(any(), eq(0L), eq(0L), eq("feishu.contact.reconcile"),
                eq("CONTACT_RECONCILE"), anyString(), eq("checked=1,left=1,disabled=0,missing=0"),
                eq(true), eq(""), eq(""), any(), any(), any());
        verify(redisTemplate).delete(FeishuContactReconcileJob.LOCK_KEY);
    }

    @Test
    void inactiveContactMarksUserDisabledWithoutRevokingRoles() {
        when(feishuContactPort.listDepartmentUsers("0", 50))
                .thenReturn(List.of(new ContactUser("u_1", "ou_1", "张三", "", "0", "总部", "INACTIVE")));
        when(appUserMapper.updateStatusAndBumpSession(TENANT_ID, USER_ID, "DISABLED")).thenReturn(1);

        job.reconcile();

        verify(appUserMapper).updateStatusAndBumpSession(TENANT_ID, USER_ID, "DISABLED");
        verify(userRoleMapper, never()).delete(any());
        verify(auditService).recordOutcome(any(), eq(0L), eq(0L), eq("feishu.contact.reconcile"),
                eq("CONTACT_RECONCILE"), anyString(), eq("checked=1,left=0,disabled=1,missing=0"),
                eq(true), eq(""), eq(""), any(), any(), any());
    }

    @Test
    void missingContactIsCountedButNotMarkedLeft() {
        when(feishuContactPort.listDepartmentUsers("0", 50))
                .thenReturn(List.of(new ContactUser("u_2", "ou_other", "李四", "", "0", "总部", "ACTIVE")));

        job.reconcile();

        verify(appUserMapper, never()).updateStatusAndBumpSession(any(Long.class), any(Long.class), any());
        verify(userRoleMapper, never()).delete(any());
        verify(auditService).recordOutcome(any(), eq(0L), eq(0L), eq("feishu.contact.reconcile"),
                eq("CONTACT_RECONCILE"), anyString(), eq("checked=1,left=0,disabled=0,missing=1"),
                eq(true), eq(""), eq(""), any(), any(), any());
    }

    @Test
    void lockNotAcquiredSkipsReconcile() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);

        job.reconcile();

        verifyNoInteractions(feishuContactPort, userIdentityMapper, appUserMapper, userRoleMapper);
        verify(redisTemplate, never()).delete(anyString());
    }

    @Test
    void contactPortFailureAuditsFailureAndReleasesLock() {
        when(feishuContactPort.listDepartmentUsers("0", 50)).thenThrow(new RuntimeException("feishu down"));

        assertThatCode(() -> job.reconcile()).doesNotThrowAnyException();

        verify(auditService).recordOutcome(any(), eq(0L), eq(0L), eq("feishu.contact.reconcile"),
                eq("CONTACT_RECONCILE"), anyString(), anyString(), eq(false), eq("C0201"), eq("feishu down"),
                any(), any(), any());
        verify(redisTemplate).delete(FeishuContactReconcileJob.LOCK_KEY);
    }

    @Test
    void emptyContactListAuditsWithoutChanges() {
        when(feishuContactPort.listDepartmentUsers("0", 50)).thenReturn(List.of());

        job.reconcile();

        verifyNoInteractions(userIdentityMapper, appUserMapper, userRoleMapper);
        verify(auditService).recordOutcome(any(), eq(0L), eq(0L), eq("feishu.contact.reconcile"),
                eq("CONTACT_RECONCILE"), anyString(), eq("contact list empty, nothing to reconcile"),
                eq(true), eq(""), eq(""), any(), any(), any());
    }
}
