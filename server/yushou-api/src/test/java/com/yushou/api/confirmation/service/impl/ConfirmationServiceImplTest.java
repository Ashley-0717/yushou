package com.yushou.api.confirmation.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.confirmation.dto.ConfirmationSummaryView;
import com.yushou.api.confirmation.dto.DecisionRequest;
import com.yushou.api.confirmation.service.ConfirmationExecutionService;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.support.RoleBasedDataScope;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.common.api.PageResult;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import com.yushou.model.entity.Confirmation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 13.9 待确认列表摘要：B2-5 relatedId 从 payload 依次取 scheduleId → draftId → workItemId → fileId。
 */
class ConfirmationServiceImplTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 200L;
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 25, 6, 0, 0, 0, ZoneOffset.UTC);

    private ConfirmationMapper confirmationMapper;
    private KbAccessService kbAccess;
    private ConfirmationExecutionService executionService;
    private ConfirmationServiceImpl service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        confirmationMapper = mock(ConfirmationMapper.class);
        TaskMapper taskMapper = mock(TaskMapper.class);
        TaskStepMapper stepMapper = mock(TaskStepMapper.class);
        TaskExecutionService taskExecution = mock(TaskExecutionService.class);
        executionService = mock(ConfirmationExecutionService.class);
        kbAccess = mock(KbAccessService.class);
        AuditService audit = mock(AuditService.class);
        service = new ConfirmationServiceImpl(confirmationMapper, taskMapper, stepMapper, taskExecution,
                executionService, kbAccess, audit, new RoleBasedDataScope(), objectMapper);

        when(kbAccess.requireUser()).thenReturn(new UserPrincipal(String.valueOf(USER_ID),
                String.valueOf(TENANT_ID), "d-1", "张三", "zhangsan@example.com",
                Set.of("EMPLOYEE"), Set.of("schedule:read"), 1));
        when(confirmationMapper.selectExpiredPending(TENANT_ID)).thenReturn(List.of());
        when(confirmationMapper.countList(anyLong(), anyLong(), anyBoolean(), any(), any())).thenReturn(5L);
    }

    private Confirmation confirmation(long id, Map<String, Object> payload) {
        Confirmation c = new Confirmation();
        c.setId(id);
        c.setTenantId(TENANT_ID);
        c.setConfirmationType("CALENDAR_UPDATE");
        c.setTitle("测试确认单");
        c.setRiskLevel("MEDIUM");
        c.setStatus("PENDING");
        c.setVersion(1);
        c.setExpiresAt(NOW.plusHours(24));
        c.setCreatedAt(NOW);
        c.setUpdatedAt(NOW);
        try {
            c.setPayload(objectMapper.writeValueAsString(payload));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return c;
    }

    @Test
    @SuppressWarnings("unchecked")
    void list_summaryRelatedIdResolvesInPriorityOrder() {
        List<Confirmation> rows = List.of(
                confirmation(1L, Map.of("scheduleId", "7001", "draftId", "5001")),
                confirmation(2L, Map.of("draftId", "5001", "workItemId", "8001")),
                confirmation(3L, Map.of("workItemId", "8001", "fileId", "9001")),
                confirmation(4L, Map.of("fileId", "9001")),
                confirmation(5L, Map.of("title", "无关联ID"))
        );
        when(confirmationMapper.selectCenterList(anyLong(), anyLong(), anyBoolean(), any(), any(),
                anyString(), anyString(), anyInt(), anyLong())).thenReturn(rows);

        PageResult<ConfirmationSummaryView> page = service.list(null, null, null, 1, 20, null, null);

        assertThat(page.getList()).extracting(ConfirmationSummaryView::relatedId)
                .containsExactly("7001", "5001", "8001", "9001", "");
    }

    @Test
    @SuppressWarnings("unchecked")
    void list_summaryRelatedIdTrimsValueAndSkipsBlankScheduleId() {
        List<Confirmation> rows = List.of(
                confirmation(1L, Map.of("scheduleId", "  ", "draftId", " 5001 ")),
                confirmation(2L, Map.of("scheduleId", "", "draftId", ""))
        );
        when(confirmationMapper.selectCenterList(anyLong(), anyLong(), anyBoolean(), any(), any(),
                anyString(), anyString(), anyInt(), anyLong())).thenReturn(rows);

        PageResult<ConfirmationSummaryView> page = service.list(List.of("PENDING"), null, "assignee",
                1, 20, "expiresAt", "ASC");

        assertThat(page.getList()).extracting(ConfirmationSummaryView::relatedId)
                .containsExactly("5001", "");
    }

    @Test
    void decide_rejectCalendarInviteNotifiesInvitationHandler() {
        Confirmation invite = confirmation(1L, Map.of("scheduleId", "7001"));
        invite.setConfirmationType("CALENDAR_INVITE");
        invite.setRequestedBy(USER_ID);
        invite.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(24));
        when(confirmationMapper.selectCenterById(1L, TENANT_ID)).thenReturn(invite);
        when(confirmationMapper.markRejected(eq(1L), eq(TENANT_ID), anyString(), eq(1))).thenReturn(1);

        service.decide("1", new DecisionRequest("REJECT", "不参加", null, 1));

        verify(executionService).handleInvitationRejected(1L, TENANT_ID);
    }
}
