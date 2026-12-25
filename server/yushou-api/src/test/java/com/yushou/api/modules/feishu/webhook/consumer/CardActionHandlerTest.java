package com.yushou.api.modules.feishu.webhook.consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.config.FeishuProperties;
import com.yushou.api.confirmation.dto.DecisionRequest;
import com.yushou.api.confirmation.service.ConfirmationService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.port.UserDirectoryPort.UserIdentity;
import com.yushou.api.modules.feishu.webhook.FeishuWebhookResult;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.WebhookEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 16.1 卡片回调处理器单测：确认/拒绝决策（带 version 与临时 AuthContext）、过期/越权 toast、打开确认单、未开通、异常传播。
 */
class CardActionHandlerTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 200L;

    private UserDirectoryPort userDirectoryPort;
    private AppUserMapper appUserMapper;
    private RoleMapper roleMapper;
    private ConfirmationService confirmationService;
    private FeishuProperties properties;
    private AuditService auditService;
    private CardActionHandler handler;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        userDirectoryPort = mock(UserDirectoryPort.class);
        appUserMapper = mock(AppUserMapper.class);
        roleMapper = mock(RoleMapper.class);
        confirmationService = mock(ConfirmationService.class);
        properties = new FeishuProperties();
        properties.setWebBaseUrl("https://yushou.yanlei.fun/");
        auditService = mock(AuditService.class);
        objectMapper = new ObjectMapper();
        handler = new CardActionHandler(userDirectoryPort, appUserMapper, roleMapper,
                confirmationService, properties, auditService);
        when(userDirectoryPort.findByFeishuIdentity("ou_op", "u_op"))
                .thenReturn(Optional.of(new UserIdentity(String.valueOf(USER_ID), String.valueOf(TENANT_ID),
                        "张三", "zs@example.com")));
        AppUser user = new AppUser();
        user.setId(USER_ID);
        user.setTenantId(TENANT_ID);
        user.setDeptId(9L);
        user.setName("张三");
        user.setEmail("zs@example.com");
        user.setStatus("ACTIVE");
        user.setSessionVersion(3);
        when(appUserMapper.selectById(USER_ID)).thenReturn(user);
        when(roleMapper.selectRoleCodes(TENANT_ID, USER_ID)).thenReturn(List.of("EMPLOYEE", "DEPT_MANAGER"));
        when(roleMapper.selectPermissionCodes(TENANT_ID, USER_ID)).thenReturn(List.of("work_item:read"));
    }

    private JsonNode payload(String action, String confirmationId, Integer version) {
        try {
            String versionJson = version == null ? "null" : String.valueOf(version);
            String value = """
                    {"action":"%s","confirmationId":"%s","taskId":"1938471029384756100","version":%s}
                    """.formatted(action, confirmationId, versionJson);
            return objectMapper.readTree("""
                    {"schema":"2.0","header":{"event_id":"fc_card","event_type":"card.action.trigger"},
                     "event":{"operator":{"open_id":"ou_op","user_id":"u_op"},
                     "action":{"tag":"button","value":%s},
                     "context":{"open_message_id":"om_1","open_chat_id":"oc_1"}}}
                    """.formatted(value));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private WebhookEvent event() {
        WebhookEvent event = new WebhookEvent();
        event.setId(9100L);
        event.setEventId("fc_card");
        event.setEventType("card.action.trigger");
        return event;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toast(CardActionResult result) {
        return (Map<String, Object>) result.response().body().get("toast");
    }

    @Test
    void approveCallsDecideWithVersionUnderOperatorPrincipalAndReturnsSuccessToast() {
        AtomicReference<UserPrincipal> principalSeen = new AtomicReference<>();
        doAnswer(inv -> {
            principalSeen.set(AuthContext.get());
            return null;
        }).when(confirmationService).decide(eq("1938471029384759001"), any(DecisionRequest.class));

        CardActionResult result = handler.handle(event(), payload("CONFIRM_APPROVE", "1938471029384759001", 0));

        assertThat(result.success()).isTrue();
        assertThat(result.response().status().value()).isEqualTo(200);
        assertThat(toast(result)).containsEntry("type", "success").containsEntry("content", "已确认，正在处理");
        ArgumentCaptor<DecisionRequest> captor = ArgumentCaptor.forClass(DecisionRequest.class);
        verify(confirmationService).decide(eq("1938471029384759001"), captor.capture());
        assertThat(captor.getValue().decision()).isEqualTo("APPROVE");
        assertThat(captor.getValue().version()).isZero();
        assertThat(captor.getValue().modifiedPayload()).isNull();

        UserPrincipal principal = principalSeen.get();
        assertThat(principal).isNotNull();
        assertThat(principal.userId()).isEqualTo("200");
        assertThat(principal.tenantId()).isEqualTo("100");
        assertThat(principal.deptId()).isEqualTo("9");
        assertThat(principal.sessionVersion()).isEqualTo(3);
        assertThat(principal.roles()).containsExactlyInAnyOrder("EMPLOYEE", "DEPT_MANAGER");
        assertThat(principal.permissions()).containsExactly("work_item:read");
        assertThat(AuthContext.get()).isNull();
    }

    @Test
    void rejectMapsToRejectDecisionAndReturnsRejectedToast() {
        CardActionResult result = handler.handle(event(), payload("CONFIRM_REJECT", "1938471029384759001", 2));

        assertThat(result.success()).isTrue();
        assertThat(toast(result)).containsEntry("type", "success").containsEntry("content", "已拒绝");
        ArgumentCaptor<DecisionRequest> captor = ArgumentCaptor.forClass(DecisionRequest.class);
        verify(confirmationService).decide(eq("1938471029384759001"), captor.capture());
        assertThat(captor.getValue().decision()).isEqualTo("REJECT");
        assertThat(captor.getValue().version()).isEqualTo(2);
        assertThat(AuthContext.get()).isNull();
    }

    @Test
    void expiredOrConflictReturnsWarningToastWithUserTip() {
        doThrow(new BizException(ErrorCode.STATE_CONFLICT, "confirmation has expired"))
                .when(confirmationService).decide(any(), any());

        CardActionResult result = handler.handle(event(), payload("CONFIRM_APPROVE", "1938471029384759001", 0));

        assertThat(result.success()).isFalse();
        assertThat(toast(result)).containsEntry("type", "warning")
                .containsEntry("content", ErrorCode.STATE_CONFLICT.getUserTip());
        assertThat(result.detail()).contains("A0430").contains("confirmation has expired");
        verify(auditService).recordOutcome(any(), eq(TENANT_ID), eq(USER_ID), eq("webhook.feishu.card_action"),
                eq("CONFIRMATION"), eq("1938471029384759001"), any(), eq(false), eq("A0430"), any(), any(), any(), any());
        assertThat(AuthContext.get()).isNull();
    }

    @Test
    void forbiddenDecisionReturnsErrorToast() {
        doThrow(new BizException(ErrorCode.DATA_FORBIDDEN, "confirmation is not accessible"))
                .when(confirmationService).decide(any(), any());

        CardActionResult result = handler.handle(event(), payload("CONFIRM_APPROVE", "1938471029384759001", 0));

        assertThat(result.success()).isFalse();
        assertThat(toast(result)).containsEntry("type", "error")
                .containsEntry("content", ErrorCode.DATA_FORBIDDEN.getUserTip());
    }

    @Test
    void openConfirmationReturnsInfoToastWithWorkbenchUrl() {
        CardActionResult result = handler.handle(event(), payload("OPEN_CONFIRMATION", "1938471029384759001", 0));

        assertThat(result.success()).isTrue();
        assertThat(toast(result)).containsEntry("type", "info");
        assertThat(String.valueOf(toast(result).get("content")))
                .contains("https://yushou.yanlei.fun/tasks?confirmationId=1938471029384759001");
        verifyNoInteractions(confirmationService);
        verify(auditService).recordOutcome(any(), eq(TENANT_ID), eq(USER_ID), eq("webhook.feishu.card_action"),
                eq("CONFIRMATION"), eq("1938471029384759001"), any(), eq(true), eq(""), eq(""), any(), any(), any());
    }

    @Test
    void unprovisionedOperatorReturnsWarningToast() {
        when(userDirectoryPort.findByFeishuIdentity("ou_op", "u_op")).thenReturn(Optional.empty());

        CardActionResult result = handler.handle(event(), payload("CONFIRM_APPROVE", "1938471029384759001", 0));

        assertThat(result.success()).isFalse();
        assertThat(toast(result)).containsEntry("type", "warning")
                .containsEntry("content", CardActionHandler.UNPROVISIONED_TEXT);
        verifyNoInteractions(confirmationService);
    }

    @Test
    void missingVersionOrConfirmationIdReturnsWarningToast() {
        CardActionResult missingVersion = handler.handle(event(), payload("CONFIRM_APPROVE", "1938471029384759001", null));
        assertThat(missingVersion.success()).isFalse();
        assertThat(toast(missingVersion)).containsEntry("type", "warning")
                .containsEntry("content", CardActionHandler.MISSING_PARAM_TEXT);

        CardActionResult missingId = handler.handle(event(), payload("CONFIRM_APPROVE", "", 0));
        assertThat(missingId.success()).isFalse();
        assertThat(toast(missingId)).containsEntry("type", "warning");
        verifyNoInteractions(confirmationService);
    }

    @Test
    void inactiveUserReturnsErrorToastWithoutDecision() {
        AppUser user = new AppUser();
        user.setId(USER_ID);
        user.setTenantId(TENANT_ID);
        user.setStatus("LEFT");
        when(appUserMapper.selectById(USER_ID)).thenReturn(user);

        CardActionResult result = handler.handle(event(), payload("CONFIRM_APPROVE", "1938471029384759001", 0));

        assertThat(result.success()).isFalse();
        assertThat(toast(result)).containsEntry("type", "error")
                .containsEntry("content", CardActionHandler.ACCOUNT_UNAVAILABLE_TEXT);
        verifyNoInteractions(confirmationService);
    }

    @Test
    void unknownActionReturnsWarningToast() {
        CardActionResult result = handler.handle(event(), payload("SOMETHING_ELSE", "1938471029384759001", 0));

        assertThat(result.success()).isFalse();
        assertThat(toast(result)).containsEntry("type", "warning")
                .containsEntry("content", CardActionHandler.INVALID_ACTION_TEXT);
        verifyNoInteractions(confirmationService);
    }

    @Test
    void systemExceptionPropagatesAndClearsAuthContext() {
        doThrow(new IllegalStateException("db down")).when(confirmationService).decide(any(), any());

        assertThatThrownBy(() -> handler.handle(event(), payload("CONFIRM_APPROVE", "1938471029384759001", 0)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("db down");
        assertThat(AuthContext.get()).isNull();
        verify(auditService).recordOutcome(any(), eq(TENANT_ID), eq(USER_ID), eq("webhook.feishu.card_action"),
                eq("CONFIRMATION"), eq("1938471029384759001"), any(), eq(false), eq("B0001"),
                eq("IllegalStateException"), any(), any(), any());
        verify(appUserMapper, never()).updateStatusAndBumpSession(anyLong(), anyLong(), any());
    }
}
