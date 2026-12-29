package com.yushou.api.workbench.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.workbench.dto.DeptMetrics;
import com.yushou.api.workbench.dto.OverviewResponse;
import com.yushou.api.workbench.dto.PendingConfirmationItem;
import com.yushou.api.workbench.dto.RecentTaskItem;
import com.yushou.api.workbench.dto.SceneEntry;
import com.yushou.api.workbench.dto.TodayScheduleItem;
import com.yushou.api.workbench.dto.WorkItemsSummary;
import com.yushou.api.workbench.enums.SceneDef;
import com.yushou.api.workbench.service.impl.DashboardServiceImpl;
import com.yushou.api.support.RoleBasedDataScope;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.NotificationMapper;
import com.yushou.mapper.ScheduleMapper;
import com.yushou.mapper.condition.ScheduleListCondition;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.WorkItemMapper;
import com.yushou.model.dto.TaskCompletionStats;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Confirmation;
import com.yushou.model.entity.Schedule;
import com.yushou.model.entity.Task;
import com.yushou.model.entity.WorkItem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DashboardServiceImplTest {

    private static final String TENANT = "100";
    private static final String USER = "200";
    private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 12, 25, 1, 0, 0, 0, ZoneOffset.UTC);

    private AppUserMapper appUserMapper;
    private ScheduleMapper scheduleMapper;
    private ConfirmationMapper confirmationMapper;
    private WorkItemMapper workItemMapper;
    private TaskMapper taskMapper;
    private NotificationMapper notificationMapper;
    private ObjectMapper objectMapper;
    private DashboardServiceImpl service;

    @BeforeEach
    void setUp() {
        appUserMapper = mock(AppUserMapper.class);
        scheduleMapper = mock(ScheduleMapper.class);
        confirmationMapper = mock(ConfirmationMapper.class);
        workItemMapper = mock(WorkItemMapper.class);
        taskMapper = mock(TaskMapper.class);
        notificationMapper = mock(NotificationMapper.class);
        objectMapper = new ObjectMapper();
        service = new DashboardServiceImpl(appUserMapper, scheduleMapper, confirmationMapper,
                workItemMapper, taskMapper, notificationMapper, new RoleBasedDataScope(), objectMapper);

        when(appUserMapper.selectOne(any())).thenReturn(null);
        when(scheduleMapper.selectVisiblePage(any())).thenReturn(List.of());
        when(confirmationMapper.selectList(any())).thenReturn(List.of());
        when(workItemMapper.selectCount(any())).thenReturn(0L);
        when(workItemMapper.selectList(any())).thenReturn(List.of());
        when(taskMapper.selectList(any())).thenReturn(List.of());
        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(appUserMapper.countActiveMembers(anyLong(), any())).thenReturn(0L);
        when(taskMapper.countActive(anyLong(), any())).thenReturn(0L);
        when(workItemMapper.countOverdueInScope(anyLong(), any())).thenReturn(0L);
        when(taskMapper.completionStats(anyLong(), any())).thenReturn(null);
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private void login(String userId, String tenantId, String deptId, String... roles) {
        AuthContext.set(new UserPrincipal(userId, tenantId, deptId, "林晓彤", "a@example.com",
                Set.of(roles), Set.of(), 0));
    }

    @Test
    void overviewEmployeeMapsAllSections() {
        login(USER, TENANT, "300", "EMPLOYEE");

        AppUser appUser = new AppUser();
        appUser.setId(200L);
        appUser.setTimeZone("Asia/Shanghai");
        when(appUserMapper.selectOne(any())).thenReturn(appUser);

        Schedule s1 = new Schedule();
        s1.setId(801L);
        s1.setTitle("产品评审");
        s1.setStartTime(T0);
        s1.setEndTime(T0.plusHours(1));
        s1.setLocation("会议室A");
        s1.setAttendees("[\"a\",\"b\",\"c\"]");
        s1.setSource("LOCAL");
        Schedule s2 = new Schedule();
        s2.setId(802L);
        s2.setStartTime(null);
        s2.setEndTime(null);
        s2.setAttendees("not-json");
        when(scheduleMapper.selectVisiblePage(any())).thenReturn(List.of(s1, s2));

        Confirmation c1 = new Confirmation();
        c1.setId(901L);
        c1.setConfirmationType("SEND_FEISHU_MESSAGE");
        c1.setTitle("发送飞书消息");
        c1.setExpiresAt(T0.plusHours(2));
        c1.setTaskId(9001L);
        Confirmation c2 = new Confirmation();
        c2.setId(902L);
        c2.setExpiresAt(null);
        when(confirmationMapper.selectList(any())).thenReturn(List.of(c1, c2));

        when(workItemMapper.selectCount(any())).thenReturn(4L, 2L, 1L);
        WorkItem w = new WorkItem();
        w.setId(701L);
        w.setTitle("整理会议纪要");
        w.setStatus("TODO");
        w.setPriority("HIGH");
        w.setDueTime(T0);
        w.setOwnerName("林晓彤");
        w.setVersion(1);
        WorkItem done = new WorkItem();
        done.setId(702L);
        done.setTitle("提交周报");
        done.setStatus("DONE");
        done.setPriority("MEDIUM");
        done.setOwnerName("林晓彤");
        done.setVersion(2);
        done.setCompletedAt(T0);
        when(workItemMapper.selectList(any())).thenReturn(List.of(w), List.of(done));

        Task t = new Task();
        t.setId(9001L);
        t.setTitle("知识问答任务");
        t.setScene("KNOWLEDGE_QA");
        t.setStatus("RUNNING");
        t.setUpdatedAt(T0);
        t.setElapsedMs(1234L);
        Task t2 = new Task();
        t2.setId(9002L);
        t2.setUpdatedAt(null);
        t2.setElapsedMs(null);
        when(taskMapper.selectList(any())).thenReturn(List.of(t, t2));

        when(notificationMapper.selectCount(any())).thenReturn(5L);

        OverviewResponse response = service.overview("2026-12-25");

        assertThat(response.roleView()).isEqualTo("EMPLOYEE");
        assertThat(response.deptMetrics()).isNull();
        assertThat(response.unreadNotificationCount()).isEqualTo(5);
        assertThat(response.quickScenes()).hasSize(SceneDef.values().length);
        assertThat(response.quickScenes().get(0).scene()).isEqualTo("MEETING_MINUTES");
        assertThat(response.quickScenes().get(0).name()).isEqualTo("会议纪要");
        assertThat(response.quickScenes().get(0).enabled()).isTrue();

        assertThat(response.todaySchedules()).hasSize(2);
        TodayScheduleItem first = response.todaySchedules().get(0);
        assertThat(first.scheduleId()).isEqualTo("801");
        assertThat(first.title()).isEqualTo("产品评审");
        assertThat(first.startTime()).isEqualTo("2026-12-25 01:00:00");
        assertThat(first.endTime()).isEqualTo("2026-12-25 02:00:00");
        assertThat(first.location()).isEqualTo("会议室A");
        assertThat(first.participantCount()).isEqualTo(3);
        assertThat(first.source()).isEqualTo("LOCAL");
        TodayScheduleItem second = response.todaySchedules().get(1);
        assertThat(second.title()).isEqualTo("");
        assertThat(second.participantCount()).isZero();
        assertThat(second.location()).isEqualTo("");
        assertThat(second.source()).isEqualTo("");
        assertThat(second.startTime()).isEqualTo("");

        assertThat(response.pendingConfirmations()).hasSize(2);
        PendingConfirmationItem pending = response.pendingConfirmations().get(0);
        assertThat(pending.confirmationId()).isEqualTo("901");
        assertThat(pending.confirmationType()).isEqualTo("SEND_FEISHU_MESSAGE");
        assertThat(pending.title()).isEqualTo("发送飞书消息");
        assertThat(pending.expiresAt()).isEqualTo("2026-12-25 03:00:00");
        assertThat(pending.taskId()).isEqualTo("9001");
        PendingConfirmationItem pending2 = response.pendingConfirmations().get(1);
        assertThat(pending2.confirmationType()).isEqualTo("");
        assertThat(pending2.title()).isEqualTo("");
        assertThat(pending2.expiresAt()).isEqualTo("");
        assertThat(pending2.taskId()).isEqualTo("");

        WorkItemsSummary summary = response.workItems();
        assertThat(summary.pendingCount()).isEqualTo(4);
        assertThat(summary.dueTodayCount()).isEqualTo(2);
        assertThat(summary.overdueCount()).isEqualTo(1);
        assertThat(summary.topItems()).hasSize(1);
        assertThat(summary.topItems().get(0).workItemId()).isEqualTo("701");
        assertThat(summary.topItems().get(0).title()).isEqualTo("整理会议纪要");
        assertThat(summary.topItems().get(0).dueTime()).isEqualTo("2026-12-25 01:00:00");
        assertThat(summary.topItems().get(0).ownerName()).isEqualTo("林晓彤");
        assertThat(summary.topItems().get(0).version()).isEqualTo(1);
        assertThat(summary.topItems().get(0).completedAt()).isEqualTo("");
        assertThat(summary.completedToday()).hasSize(1);
        assertThat(summary.completedToday().get(0).workItemId()).isEqualTo("702");
        assertThat(summary.completedToday().get(0).title()).isEqualTo("提交周报");
        assertThat(summary.completedToday().get(0).status()).isEqualTo("DONE");
        assertThat(summary.completedToday().get(0).version()).isEqualTo(2);
        assertThat(summary.completedToday().get(0).completedAt()).isEqualTo("2026-12-25 01:00:00");

        assertThat(response.recentTasks()).hasSize(2);
        RecentTaskItem recent = response.recentTasks().get(0);
        assertThat(recent.taskId()).isEqualTo("9001");
        assertThat(recent.title()).isEqualTo("知识问答任务");
        assertThat(recent.scene()).isEqualTo("KNOWLEDGE_QA");
        assertThat(recent.status()).isEqualTo("RUNNING");
        assertThat(recent.updatedAt()).isEqualTo("2026-12-25 01:00:00");
        assertThat(recent.elapsedMs()).isEqualTo(1234L);
        RecentTaskItem recent2 = response.recentTasks().get(1);
        assertThat(recent2.title()).isEqualTo("");
        assertThat(recent2.scene()).isEqualTo("");
        assertThat(recent2.status()).isEqualTo("");
        assertThat(recent2.updatedAt()).isEqualTo("");
        assertThat(recent2.elapsedMs()).isZero();
    }

    @Test
    void overviewDeptManagerComputesDeptMetrics() {
        login(USER, TENANT, "300", "DEPT_MANAGER");

        when(appUserMapper.countActiveMembers(100L, 300L)).thenReturn(10L);
        when(taskMapper.countActive(100L, 300L)).thenReturn(6L);
        when(workItemMapper.countOverdueInScope(100L, 300L)).thenReturn(2L);
        TaskCompletionStats stats = new TaskCompletionStats();
        stats.setSucceeded(3L);
        stats.setTotal(4L);
        when(taskMapper.completionStats(100L, 300L)).thenReturn(stats);

        OverviewResponse response = service.overview(null);

        assertThat(response.roleView()).isEqualTo("DEPT_MANAGER");
        DeptMetrics metrics = response.deptMetrics();
        assertThat(metrics).isNotNull();
        assertThat(metrics.deptTaskCompletionRate()).isEqualTo("0.7500");
        assertThat(metrics.overdueCount()).isEqualTo(2);
        assertThat(metrics.activeTaskCount()).isEqualTo(6);
        assertThat(metrics.memberCount()).isEqualTo(10);
    }

    @Test
    void overviewDeptManagerWithInvalidDeptIdFallsBackToNullScope() {
        login(USER, TENANT, "not-a-number", "DEPT_MANAGER");

        service.overview(null);

        verify(appUserMapper).countActiveMembers(100L, null);
        verify(taskMapper).countActive(100L, null);
        verify(workItemMapper).countOverdueInScope(100L, null);
        verify(taskMapper).completionStats(100L, null);
    }

    @Test
    void overviewDeptManagerWithBlankDeptIdPassesNullScope() {
        login(USER, TENANT, "", "DEPT_MANAGER");

        service.overview(null);

        verify(appUserMapper).countActiveMembers(100L, null);
    }

    @Test
    void overviewExecutiveUsesTenantScopeIgnoringDeptId() {
        login(USER, TENANT, "300", "EXECUTIVE");

        OverviewResponse response = service.overview(null);

        assertThat(response.roleView()).isEqualTo("EXECUTIVE");
        verify(appUserMapper).countActiveMembers(100L, null);
        assertThat(response.deptMetrics().deptTaskCompletionRate()).isEqualTo("0.0000");
    }

    @Test
    void overviewPlatformAdminGetsExecutiveViewWithNullSucceeded() {
        login(USER, TENANT, "300", "PLATFORM_ADMIN");

        TaskCompletionStats stats = new TaskCompletionStats();
        stats.setSucceeded(null);
        stats.setTotal(5L);
        when(taskMapper.completionStats(100L, null)).thenReturn(stats);

        OverviewResponse response = service.overview(null);

        assertThat(response.roleView()).isEqualTo("EXECUTIVE");
        assertThat(response.deptMetrics().deptTaskCompletionRate()).isEqualTo("0.0000");
    }

    @Test
    void overviewUsesDefaultDateWhenParamBlank() {
        login(USER, TENANT, "300", "EMPLOYEE");

        OverviewResponse response = service.overview("   ");

        assertThat(response).isNotNull();
        assertThat(response.todaySchedules()).isEmpty();
    }

    @Test
    void overviewRejectsInvalidDate() {
        login(USER, TENANT, "300", "EMPLOYEE");

        assertThatThrownBy(() -> service.overview("2026/12/25"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("date must be yyyy-MM-dd");
    }

    @Test
    void overviewFallsBackToDefaultZoneWhenUserTimeZoneInvalidOrBlank() {
        login(USER, TENANT, "300", "EMPLOYEE");
        AppUser appUser = new AppUser();
        appUser.setTimeZone("Bad/Zone");
        when(appUserMapper.selectOne(any())).thenReturn(appUser);

        assertThat(service.overview("2026-12-25")).isNotNull();

        appUser.setTimeZone(" Asia/Shanghai ");
        assertThat(service.overview("2026-12-25")).isNotNull();

        appUser.setTimeZone("");
        assertThat(service.overview("2026-12-25")).isNotNull();
    }

    @Test
    void overviewTreatsNonArrayAttendeesAsZero() {
        login(USER, TENANT, "300", "EMPLOYEE");
        Schedule s = new Schedule();
        s.setId(801L);
        s.setAttendees("{\"not\":\"array\"}");
        when(scheduleMapper.selectVisiblePage(any())).thenReturn(List.of(s));

        OverviewResponse response = service.overview("2026-12-25");

        assertThat(response.todaySchedules().get(0).participantCount()).isZero();
    }

    @Test
    void overviewTodaySchedulesUseCalendarVisibilityAndDataScope() {
        login(USER, TENANT, "300", "EMPLOYEE");
        service.overview("2026-12-25");
        ArgumentCaptor<ScheduleListCondition> employeeCaptor = ArgumentCaptor.forClass(ScheduleListCondition.class);
        verify(scheduleMapper).selectVisiblePage(employeeCaptor.capture());
        ScheduleListCondition employeeCondition = employeeCaptor.getValue();
        assertThat(employeeCondition.allScope()).isFalse();
        assertThat(employeeCondition.userId()).isEqualTo(200L);
        assertThat(employeeCondition.userIdText()).isEqualTo("200");

        login(USER, TENANT, "300", "PLATFORM_ADMIN");
        service.overview("2026-12-25");
        ArgumentCaptor<ScheduleListCondition> adminCaptor = ArgumentCaptor.forClass(ScheduleListCondition.class);
        verify(scheduleMapper, org.mockito.Mockito.times(2)).selectVisiblePage(adminCaptor.capture());
        ScheduleListCondition adminCondition = adminCaptor.getAllValues().get(1);
        assertThat(adminCondition.allScope()).isTrue();
    }

    @Test
    void overviewUnauthenticated() {
        AuthContext.clear();

        assertThatThrownBy(() -> service.overview(null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0201"));
    }

    @Test
    void overviewInvalidTenantPrincipal() {
        login(USER, "abc", "300", "EMPLOYEE");

        assertThatThrownBy(() -> service.overview(null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0202"));
    }

    @Test
    void overviewInvalidUserPrincipal() {
        login("xyz", TENANT, "300", "EMPLOYEE");

        assertThatThrownBy(() -> service.overview(null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0202"));
    }

    @Test
    void overviewExecutiveTakesPrecedenceOverDeptManager() {
        login(USER, TENANT, "300", "DEPT_MANAGER", "EXECUTIVE");

        OverviewResponse response = service.overview(null);

        assertThat(response.roleView()).isEqualTo("EXECUTIVE");
        verify(appUserMapper).countActiveMembers(100L, null);
    }

    @Test
    void overviewDeptMetricsTreatsNullTotalAsZero() {
        login(USER, TENANT, "300", "DEPT_MANAGER");
        TaskCompletionStats stats = new TaskCompletionStats();
        stats.setSucceeded(3L);
        stats.setTotal(null);
        when(taskMapper.completionStats(100L, 300L)).thenReturn(stats);

        OverviewResponse response = service.overview(null);

        assertThat(response.deptMetrics().deptTaskCompletionRate()).isEqualTo("0.0000");
    }

    @Test
    void scenesReturnsAllScenesForAuthenticatedUser() {
        login(USER, TENANT, "300", "EMPLOYEE");

        List<SceneEntry> scenes = service.scenes("300", "EMPLOYEE");

        assertThat(scenes).hasSize(SceneDef.values().length);
        assertThat(scenes.get(0).scene()).isEqualTo("MEETING_MINUTES");
        assertThat(scenes.get(0).name()).isEqualTo("会议纪要");
        assertThat(scenes.get(0).description()).isEqualTo("录音转写、生成纪要与待办");
        assertThat(scenes.get(0).enabled()).isTrue();
        assertThat(scenes.get(0).sort()).isEqualTo(1);
        assertThat(scenes.get(0).recommendedTemplates()).isEmpty();
        assertThat(scenes.get(scenes.size() - 1).scene()).isEqualTo("TASK_COLLABORATION");
        assertThat(scenes.get(scenes.size() - 1).sort()).isEqualTo(5);
        verify(appUserMapper, never()).selectOne(any());
    }

    @Test
    void scenesUnauthenticated() {
        AuthContext.clear();

        assertThatThrownBy(() -> service.scenes("300", "EMPLOYEE"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0201"));
    }
}
