package com.yushou.api.modules.feishu.webhook.consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.mapper.UserRoleMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.UserIdentity;
import com.yushou.model.entity.WebhookEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 16.1 通讯录变更事件处理单测：离职置 LEFT + sessionVersion+1 + 回收角色、停用、改名、新建/部门事件忽略。
 */
class ContactChangeHandlerTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 200L;

    private UserIdentityMapper userIdentityMapper;
    private AppUserMapper appUserMapper;
    private UserRoleMapper userRoleMapper;
    private AuditService auditService;
    private ContactChangeHandler handler;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        userIdentityMapper = mock(UserIdentityMapper.class);
        appUserMapper = mock(AppUserMapper.class);
        userRoleMapper = mock(UserRoleMapper.class);
        auditService = mock(AuditService.class);
        objectMapper = new ObjectMapper();
        handler = new ContactChangeHandler(userIdentityMapper, appUserMapper, userRoleMapper, auditService);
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
        user.setName("张三");
        user.setStatus("ACTIVE");
        user.setSessionVersion(1);
        when(appUserMapper.selectById(USER_ID)).thenReturn(user);
    }

    private WebhookEvent event(String eventType) {
        WebhookEvent event = new WebhookEvent();
        event.setId(9200L);
        event.setEventId("fc_contact");
        event.setEventType(eventType);
        return event;
    }

    private JsonNode payload(String eventJson) {
        try {
            return objectMapper.readTree("""
                    {"schema":"2.0","header":{"event_id":"fc_contact","event_type":"contact.user.deleted_v3"},
                     "event":%s}
                    """.formatted(eventJson));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void supportsUserAndDepartmentContactEvents() {
        assertThat(handler.supports("contact.user.deleted_v3")).isTrue();
        assertThat(handler.supports("contact.user.updated_v3")).isTrue();
        assertThat(handler.supports("contact.user.created_v3")).isTrue();
        assertThat(handler.supports("contact.department.updated_v3")).isTrue();
        assertThat(handler.supports("user_leave")).isTrue();
        assertThat(handler.supports("im.message.receive_v1")).isFalse();
        assertThat(handler.supports(null)).isFalse();
    }

    @Test
    void deletedUserEventMarksLeftBumpsSessionAndRevokesRoles() {
        WebhookEvent event = event("contact.user.deleted_v3");

        WebhookHandleResult result = handler.handle(event, payload("{\"object\":{\"open_id\":\"ou_1\"}}"));

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        assertThat(event.getTenantId()).isEqualTo(TENANT_ID);
        verify(appUserMapper).updateStatusAndBumpSession(TENANT_ID, USER_ID, "LEFT");
        verify(userRoleMapper).delete(any());
        verify(auditService).recordOutcome(any(), eq(TENANT_ID), eq(USER_ID),
                eq("webhook.feishu.contact.user.deleted_v3"), eq("WEBHOOK_EVENT"), eq("fc_contact"),
                any(), eq(true), eq(""), eq(""), any(), any(), any());
    }

    @Test
    void updatedEventWithResignedStatusMarksLeft() {
        WebhookEvent event = event("contact.user.updated_v3");

        WebhookHandleResult result = handler.handle(event,
                payload("{\"object\":{\"open_id\":\"ou_1\",\"status\":{\"is_resigned\":true}}}"));

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        verify(appUserMapper).updateStatusAndBumpSession(TENANT_ID, USER_ID, "LEFT");
        verify(userRoleMapper).delete(any());
    }

    @Test
    void updatedEventWithDeactivatedStatusMarksDisabled() {
        WebhookEvent event = event("contact.user.updated_v3");

        WebhookHandleResult result = handler.handle(event,
                payload("{\"object\":{\"open_id\":\"ou_1\",\"status\":{\"is_resigned\":false,\"is_activated\":false}}}"));

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        verify(appUserMapper).updateStatusAndBumpSession(TENANT_ID, USER_ID, "DISABLED");
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    void updatedEventWithNewNameUpdatesNameAndBumpsSession() {
        WebhookEvent event = event("contact.user.updated_v3");

        WebhookHandleResult result = handler.handle(event,
                payload("{\"object\":{\"open_id\":\"ou_1\",\"name\":\"张三丰\",\"status\":{\"is_resigned\":false,\"is_activated\":true}}}"));

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        verify(appUserMapper).updateNameAndBumpSession(TENANT_ID, USER_ID, "张三丰");
        verify(appUserMapper, never()).updateStatusAndBumpSession(any(Long.class), any(Long.class), any());
    }

    @Test
    void updatedEventWithoutChangesIsIgnored() {
        WebhookEvent event = event("contact.user.updated_v3");

        WebhookHandleResult result = handler.handle(event,
                payload("{\"object\":{\"open_id\":\"ou_1\",\"name\":\"张三\",\"status\":{\"is_resigned\":false,\"is_activated\":true}}}"));

        assertThat(result.status().name()).isEqualTo("IGNORED");
        verify(appUserMapper, never()).updateNameAndBumpSession(any(Long.class), any(Long.class), any());
        verify(appUserMapper, never()).updateStatusAndBumpSession(any(Long.class), any(Long.class), any());
    }

    @Test
    void createdUserEventIsIgnoredBecauseProvisioningIsAdminControlled() {
        WebhookHandleResult result = handler.handle(event("contact.user.created_v3"),
                payload("{\"object\":{\"open_id\":\"ou_1\",\"name\":\"新人\"}}"));

        assertThat(result.status().name()).isEqualTo("IGNORED");
        verifyNoInteractions(appUserMapper, userRoleMapper);
    }

    @Test
    void departmentEventIsIgnored() {
        WebhookHandleResult result = handler.handle(event("contact.department.updated_v3"),
                payload("{\"object\":{\"open_department_id\":\"od-1\"}}"));

        assertThat(result.status().name()).isEqualTo("IGNORED");
        assertThat(result.detail()).contains("department event");
        verifyNoInteractions(userIdentityMapper, appUserMapper, userRoleMapper);
    }

    @Test
    void unknownIdentityIsIgnored() {
        when(userIdentityMapper.selectList(any())).thenReturn(List.of());

        WebhookHandleResult result = handler.handle(event("contact.user.deleted_v3"),
                payload("{\"object\":{\"open_id\":\"ou_unknown\"}}"));

        assertThat(result.status().name()).isEqualTo("IGNORED");
        assertThat(result.detail()).contains("identity not bound");
        verifyNoInteractions(appUserMapper, userRoleMapper);
    }

    @Test
    void eventWithoutOpenIdIsIgnored() {
        WebhookHandleResult result = handler.handle(event("contact.user.deleted_v3"), payload("{\"object\":{}}"));

        assertThat(result.status().name()).isEqualTo("IGNORED");
        verifyNoInteractions(userIdentityMapper, appUserMapper);
    }
}
