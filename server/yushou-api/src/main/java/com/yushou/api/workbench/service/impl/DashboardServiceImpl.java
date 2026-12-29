package com.yushou.api.workbench.service.impl;

import com.yushou.api.auth.service.DataScopeService;
import com.yushou.api.auth.service.EffectiveDataScope;
import com.yushou.api.workbench.service.DashboardService;

import com.yushou.api.framework.auth.AuthContext;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.api.workbench.dto.DeptMetrics;
import com.yushou.api.workbench.dto.OverviewResponse;
import com.yushou.api.workbench.dto.PendingConfirmationItem;
import com.yushou.api.workbench.dto.QuickSceneItem;
import com.yushou.api.workbench.dto.RecentTaskItem;
import com.yushou.api.workbench.dto.SceneEntry;
import com.yushou.api.workbench.dto.TodayScheduleItem;
import com.yushou.api.workbench.dto.WorkItemBrief;
import com.yushou.api.workbench.dto.WorkItemsSummary;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Confirmation;
import com.yushou.model.entity.Notification;
import com.yushou.model.entity.Schedule;
import com.yushou.model.entity.Task;
import com.yushou.model.entity.WorkItem;
import com.yushou.api.workbench.enums.SceneDef;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.NotificationMapper;
import com.yushou.mapper.ScheduleMapper;
import com.yushou.mapper.condition.ScheduleListCondition;
import com.yushou.model.dto.TaskCompletionStats;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.WorkItemMapper;
import com.yushou.api.util.TimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;

/**
 * 第六章 工作台：6.1 概览、6.2 场景入口与模板推荐。
 */
@Service
public class DashboardServiceImpl implements DashboardService {

    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");
    private static final List<String> OPEN_WORK_ITEM_STATUS = List.of("TODO", "DOING");

    private final AppUserMapper appUserMapper;
    private final ScheduleMapper scheduleMapper;
    private final ConfirmationMapper confirmationMapper;
    private final WorkItemMapper workItemMapper;
    private final TaskMapper taskMapper;
    private final NotificationMapper notificationMapper;
    private final DataScopeService dataScopeService;
    private final ObjectMapper objectMapper;

    public DashboardServiceImpl(AppUserMapper appUserMapper,
                            ScheduleMapper scheduleMapper,
                            ConfirmationMapper confirmationMapper,
                            WorkItemMapper workItemMapper,
                            TaskMapper taskMapper,
                            NotificationMapper notificationMapper,
                            DataScopeService dataScopeService,
                            ObjectMapper objectMapper) {
        this.appUserMapper = appUserMapper;
        this.scheduleMapper = scheduleMapper;
        this.confirmationMapper = confirmationMapper;
        this.workItemMapper = workItemMapper;
        this.taskMapper = taskMapper;
        this.notificationMapper = notificationMapper;
        this.dataScopeService = dataScopeService;
        this.objectMapper = objectMapper;
    }

    /** 6.1 工作台概览 */
    @Override
    public OverviewResponse overview(String dateParam) {
        UserPrincipal user = requireUser();
        long tenantId = parseId(user.tenantId(), "tenantId");
        long userId = parseId(user.userId(), "userId");

        AppUser appUser = appUserMapper.selectOne(new LambdaQueryWrapper<AppUser>()
                .eq(AppUser::getId, userId)
                .eq(AppUser::getTenantId, tenantId));
        ZoneId zone = resolveZone(appUser == null ? null : appUser.getTimeZone());
        LocalDate day = resolveDate(dateParam, zone);
        OffsetDateTime dayStart = day.atStartOfDay(zone).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
        OffsetDateTime dayEnd = day.plusDays(1).atStartOfDay(zone).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        EffectiveDataScope scope = dataScopeService.resolve(user);
        String roleView = resolveRoleView(scope);

        // 今日日程与 11.4 日历列表共用可见性口径：全租户数据范围看全部，普通角色看本人组织或参会
        List<TodayScheduleItem> todaySchedules = loadTodaySchedules(tenantId, userId, scope.isAll(),
                dayStart, dayEnd);
        List<PendingConfirmationItem> pendingConfirmations = loadPendingConfirmations(tenantId, userId, now);
        WorkItemsSummary workItems = loadWorkItems(tenantId, userId, dayStart, dayEnd, now);
        List<RecentTaskItem> recentTasks = loadRecentTasks(tenantId, userId);
        int unreadNotificationCount = Math.toIntExact(notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getTenantId, tenantId)
                .eq(Notification::getUserId, userId)
                .eq(Notification::getReadStatus, "UNREAD")
                .isNull(Notification::getDeletedAt)));
        List<QuickSceneItem> quickScenes = Arrays.stream(SceneDef.values())
                .map(s -> new QuickSceneItem(s.name(), s.displayName(), true))
                .toList();
        DeptMetrics deptMetrics = "EMPLOYEE".equals(roleView) ? null : loadDeptMetrics(tenantId, roleView, user.deptId());

        return new OverviewResponse(roleView, todaySchedules, pendingConfirmations, workItems,
                recentTasks, unreadNotificationCount, quickScenes, deptMetrics);
    }

    /** 6.2 场景入口与模板推荐 */
    @Override
    public List<SceneEntry> scenes(String deptId, String role) {
        // V1.0 所有角色返回相同场景清单；deptId / role 预留给后续按角色/部门裁剪
        requireUser();
        // 模板表尚未在 V1.0 数据库设计中落地（templateId 由管理后台模板管理提供），先返回空数组
        return Arrays.stream(SceneDef.values())
                .map(s -> new SceneEntry(s.name(), s.displayName(), s.description(), true, s.sort(), List.of()))
                .toList();
    }

    private List<TodayScheduleItem> loadTodaySchedules(long tenantId, long userId, boolean allScope,
                                                       OffsetDateTime dayStart, OffsetDateTime dayEnd) {
        ScheduleListCondition condition = new ScheduleListCondition(tenantId, userId, String.valueOf(userId),
                allScope, dayStart, dayEnd, true, 100, 0L);
        List<Schedule> schedules = scheduleMapper.selectVisiblePage(condition);
        if (schedules == null || schedules.isEmpty()) {
            return List.of();
        }
        return schedules.stream()
                .map(s -> new TodayScheduleItem(
                        String.valueOf(s.getId()),
                        nullToEmpty(s.getTitle()),
                        TimeFormat.gmt(s.getStartTime()),
                        TimeFormat.gmt(s.getEndTime()),
                        nullToEmpty(s.getLocation()),
                        countAttendees(s.getAttendees()),
                        nullToEmpty(s.getSource())))
                .toList();
    }

    private List<PendingConfirmationItem> loadPendingConfirmations(long tenantId, long userId, OffsetDateTime now) {
        // “待我确认”：当前用户发起（requested_by）且仍为 PENDING、未过期，按过期时间升序最多 10 条
        List<Confirmation> list = confirmationMapper.selectList(new LambdaQueryWrapper<Confirmation>()
                .eq(Confirmation::getTenantId, tenantId)
                .eq(Confirmation::getRequestedBy, userId)
                .eq(Confirmation::getStatus, "PENDING")
                .gt(Confirmation::getExpiresAt, now)
                .orderByAsc(Confirmation::getExpiresAt)
                .last("LIMIT 10"));
        return list.stream()
                .map(c -> new PendingConfirmationItem(
                        String.valueOf(c.getId()),
                        nullToEmpty(c.getConfirmationType()),
                        nullToEmpty(c.getTitle()),
                        TimeFormat.gmt(c.getExpiresAt()),
                        c.getTaskId() == null ? "" : String.valueOf(c.getTaskId())))
                .toList();
    }

    private WorkItemsSummary loadWorkItems(long tenantId, long userId,
                                           OffsetDateTime dayStart, OffsetDateTime dayEnd, OffsetDateTime now) {
        // 我的待办只展示未过期的待办；已过截止时间的算过期任务，不在工作台这里显示
        long pendingCount = workItemMapper.selectCount(activeWorkItemQuery(tenantId, userId, now));
        long dueTodayCount = workItemMapper.selectCount(openWorkItemQuery(tenantId, userId)
                .ge(WorkItem::getDueTime, dayStart)
                .lt(WorkItem::getDueTime, dayEnd));
        long overdueCount = workItemMapper.selectCount(openWorkItemQuery(tenantId, userId)
                .lt(WorkItem::getDueTime, now));
        // 排序：先按程度（紧急 > 高 > 中 > 低），同程度再按截止时间从近到远
        List<WorkItem> topItems = workItemMapper.selectList(activeWorkItemQuery(tenantId, userId, now)
                .last("ORDER BY CASE priority WHEN 'URGENT' THEN 0 WHEN 'HIGH' THEN 1 "
                        + "WHEN 'MEDIUM' THEN 2 WHEN 'LOW' THEN 3 ELSE 4 END, "
                        + "due_time ASC NULLS LAST, id DESC LIMIT 5"));
        List<WorkItemBrief> briefs = topItems.stream().map(this::toBrief).toList();
        // 今日已完成：勾选后不立即从工作台消失，保留在卡片中并可撤销；只取当天完成、最多 2 条（卡片总计最多 7 行）
        List<WorkItem> completed = workItemMapper.selectList(new LambdaQueryWrapper<WorkItem>()
                .eq(WorkItem::getTenantId, tenantId)
                .eq(WorkItem::getOwnerId, userId)
                .eq(WorkItem::getStatus, "DONE")
                .isNull(WorkItem::getDeletedAt)
                .ge(WorkItem::getCompletedAt, dayStart)
                .lt(WorkItem::getCompletedAt, dayEnd)
                .orderByDesc(WorkItem::getCompletedAt)
                .last("LIMIT 2"));
        List<WorkItemBrief> completedBriefs = completed == null
                ? List.of()
                : completed.stream().map(this::toBrief).toList();
        return new WorkItemsSummary(pendingCount, dueTodayCount, overdueCount, briefs, completedBriefs);
    }

    private WorkItemBrief toBrief(WorkItem w) {
        return new WorkItemBrief(
                String.valueOf(w.getId()),
                nullToEmpty(w.getTitle()),
                nullToEmpty(w.getStatus()),
                nullToEmpty(w.getPriority()),
                TimeFormat.gmt(w.getDueTime()),
                nullToEmpty(w.getOwnerName()),
                w.getVersion() == null ? 0 : w.getVersion(),
                TimeFormat.gmt(w.getCompletedAt()));
    }

    /** 每次调用返回新的条件对象，避免条件在多次查询间累加 */
    private LambdaQueryWrapper<WorkItem> openWorkItemQuery(long tenantId, long userId) {
        return new LambdaQueryWrapper<WorkItem>()
                .eq(WorkItem::getTenantId, tenantId)
                .eq(WorkItem::getOwnerId, userId)
                .in(WorkItem::getStatus, OPEN_WORK_ITEM_STATUS)
                .isNull(WorkItem::getDeletedAt);
    }

    /** 未过期的待办：没设截止时间，或截止时间还没到 */
    private LambdaQueryWrapper<WorkItem> activeWorkItemQuery(long tenantId, long userId, OffsetDateTime now) {
        return openWorkItemQuery(tenantId, userId)
                .and(w -> w.isNull(WorkItem::getDueTime).or().ge(WorkItem::getDueTime, now));
    }

    private List<RecentTaskItem> loadRecentTasks(long tenantId, long userId) {
        // 排序：未结束的任务在前（待开始/进行中/待确认/暂停），已结束的（成功/失败/取消）沉底，同档按更新时间从新到旧
        List<Task> tasks = taskMapper.selectList(new LambdaQueryWrapper<Task>()
                .eq(Task::getTenantId, tenantId)
                .eq(Task::getUserId, userId)
                .isNull(Task::getConversationId)
                .last("ORDER BY CASE WHEN status IN ('SUCCEEDED', 'FAILED', 'CANCELLED') THEN 1 ELSE 0 END, "
                        + "updated_at DESC, id DESC LIMIT 7"));
        return tasks.stream()
                .map(t -> new RecentTaskItem(
                        String.valueOf(t.getId()),
                        nullToEmpty(t.getTitle()),
                        nullToEmpty(t.getScene()),
                        nullToEmpty(t.getStatus()),
                        TimeFormat.gmt(t.getUpdatedAt()),
                        t.getElapsedMs() == null ? 0L : t.getElapsedMs()))
                .toList();
    }

    private DeptMetrics loadDeptMetrics(long tenantId, String roleView, String deptIdRaw) {
        // 部门主管看本部门；管理者看整个租户（deptId 传 null）
        Long deptId = "DEPT_MANAGER".equals(roleView) ? parseNullableId(deptIdRaw) : null;
        long memberCount = appUserMapper.countActiveMembers(tenantId, deptId);
        long activeTaskCount = taskMapper.countActive(tenantId, deptId);
        long overdueCount = workItemMapper.countOverdueInScope(tenantId, deptId);
        TaskCompletionStats stats = taskMapper.completionStats(tenantId, deptId);
        long total = stats == null || stats.getTotal() == null ? 0L : stats.getTotal();
        long succeeded = stats == null || stats.getSucceeded() == null ? 0L : stats.getSucceeded();
        String rate = total == 0
                ? "0.0000"
                : BigDecimal.valueOf(succeeded).divide(BigDecimal.valueOf(total), 4, RoundingMode.HALF_UP).toPlainString();
        return new DeptMetrics(rate, overdueCount, activeTaskCount, memberCount);
    }

    /** 视图口径由统一数据范围解析决定：ALL → EXECUTIVE（租户汇总），DEPT/CUSTOM_DEPT → DEPT_MANAGER，SELF → EMPLOYEE */
    private String resolveRoleView(EffectiveDataScope scope) {
        if (scope.isAll()) {
            return "EXECUTIVE";
        }
        if (scope.hasDept()) {
            return "DEPT_MANAGER";
        }
        return "EMPLOYEE";
    }

    private int countAttendees(String attendeesJson) {
        if (!StringUtils.hasText(attendeesJson)) {
            return 0;
        }
        try {
            JsonNode node = objectMapper.readTree(attendeesJson);
            return node != null && node.isArray() ? node.size() : 0;
        } catch (JsonProcessingException e) {
            return 0;
        }
    }

    private ZoneId resolveZone(String timeZone) {
        if (!StringUtils.hasText(timeZone)) {
            return DEFAULT_ZONE;
        }
        try {
            return ZoneId.of(timeZone.trim());
        } catch (Exception e) {
            return DEFAULT_ZONE;
        }
    }

    private LocalDate resolveDate(String dateParam, ZoneId zone) {
        if (!StringUtils.hasText(dateParam)) {
            return LocalDate.now(zone);
        }
        try {
            return LocalDate.parse(dateParam.trim());
        } catch (DateTimeParseException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "date must be yyyy-MM-dd");
        }
    }

    private UserPrincipal requireUser() {
        UserPrincipal user = AuthContext.get();
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED);
        }
        return user;
    }

    private long parseId(String raw, String field) {
        try {
            return Long.parseLong(raw);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "invalid principal: " + field);
        }
    }

    private Long parseNullableId(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
