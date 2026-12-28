package com.yushou.api.modules.workitem.service.impl;

import com.yushou.api.document.service.DocumentService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.meeting.service.MeetingService;
import com.yushou.api.modules.common.port.AuditPort;
import com.yushou.api.modules.common.port.ConfirmationPort;
import com.yushou.api.modules.common.port.TaskPort;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.support.AuditOutcome;
import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.common.vo.TaskAcceptedVO;
import com.yushou.api.modules.workitem.dto.AddCommentRequest;
import com.yushou.api.modules.workitem.dto.CreateWorkItemRequest;
import com.yushou.api.modules.workitem.dto.ExtractWorkItemsRequest;
import com.yushou.api.modules.workitem.dto.UpdateWorkItemRequest;
import com.yushou.api.modules.workitem.dto.UpdateWorkItemStatusRequest;
import com.yushou.api.modules.workitem.dto.WorkItemBoardQuery;
import com.yushou.api.modules.workitem.dto.WorkItemListQuery;
import com.yushou.api.modules.workitem.dto.WorkItemSyncRequest;
import com.yushou.api.modules.workitem.service.WorkItemService;
import com.yushou.api.modules.workitem.vo.WorkItemBoardColumnVO;
import com.yushou.api.modules.workitem.vo.WorkItemBoardSummaryVO;
import com.yushou.api.modules.workitem.vo.WorkItemBoardVO;
import com.yushou.api.modules.workitem.vo.WorkItemBriefVO;
import com.yushou.api.modules.workitem.vo.WorkItemCommentCreatedVO;
import com.yushou.api.modules.workitem.vo.WorkItemCommentVO;
import com.yushou.api.modules.workitem.vo.WorkItemDeleteVO;
import com.yushou.api.modules.workitem.vo.WorkItemVO;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.ConversationMessageMapper;
import com.yushou.mapper.WorkItemCommentMapper;
import com.yushou.mapper.WorkItemMapper;
import com.yushou.mapper.condition.WorkItemListCondition;
import com.yushou.model.entity.ConversationMessage;
import com.yushou.model.entity.WorkItem;
import com.yushou.model.entity.WorkItemComment;
import com.yushou.model.enums.ConfirmationConfirmationType;
import com.yushou.model.enums.ConfirmationRiskLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 第十二章 任务协同（12.1~12.11）真实实现。
 *
 * <p>数据表：work_item（业务待办）与 work_item_comment（评论）；外部依赖一律走端口或对方 Service 接口：
 * UserDirectoryPort（责任人/姓名解析与部门校验）、TaskPort（12.4 创建 TASK_COLLABORATION 异步提取任务，
 * 不直接落库）、ConfirmationPort（12.11 只创建 WORK_ITEM_SYNC 确认单返回 202，不直接调飞书任务接口）、
 * AuditPort（写操作审计）；12.4 的来源可读性校验分别复用 MeetingService / DocumentService 与
 * ConversationMessageMapper（会话仅本人可见，无按消息 ID 查询的 Service 方法）。</p>
 *
 * <p>数据范围（12.1/12.3）：view=mine（默认，我负责或我创建）、dept（需 DEPT_MANAGER/PLATFORM_ADMIN/EXECUTIVE，
 * 部门主管仅限本部门，管理员可指定 deptId，缺省取本人部门）、all（仅 PLATFORM_ADMIN/EXECUTIVE）；越权 A0302。</p>
 *
 * <p>权限口径：详情/评论列表/添加评论 = 可见（创建人、责任人、同部门主管、管理员）；修改/状态变更/同步 =
 * 创建人、责任人、部门主管（授权范围内）、管理员；删除 = 创建人或管理员。不存在/已删除 A0420。</p>
 *
 * <p>状态流转（12.7）：TODO→DOING/DONE/CANCELLED、DOING→TODO/DONE/CANCELLED、DONE→TODO、CANCELLED→TODO；
 * 完成时写入 completedAt，重新打开清空；非法流转 A0430。已同步飞书（externalTaskId 非空）的待办在修改/
 * 状态变更后置 syncStatus=PENDING_SYNC，等待 12.11 再次提交同步。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkItemServiceImpl implements WorkItemService {

    private static final Set<String> WORK_ITEM_SORT_FIELDS = PageQuery.allow("dueTime", "createdAt", "updatedAt");
    private static final Set<String> COMMENT_SORT_FIELDS = PageQuery.allow("createdAt");
    private static final Set<String> STATUSES = Set.of("TODO", "DOING", "DONE", "CANCELLED");
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");
    private static final Set<String> SOURCE_TYPES = Set.of("TEXT", "MEETING_MINUTES", "DOCUMENT", "CONVERSATION_MESSAGE");
    private static final Set<String> DEPT_VIEW_ROLES = Set.of("DEPT_MANAGER", "PLATFORM_ADMIN", "EXECUTIVE");
    private static final Set<String> ADMIN_ROLES = Set.of("PLATFORM_ADMIN", "EXECUTIVE");
    private static final List<String> BOARD_STATUSES = List.of("TODO", "DOING", "DONE");
    private static final Map<String, Set<String>> ALLOWED_TRANSITIONS = Map.of(
            "TODO", Set.of("DOING", "DONE", "CANCELLED"),
            "DOING", Set.of("TODO", "DONE", "CANCELLED"),
            "DONE", Set.of("TODO"),
            "CANCELLED", Set.of("TODO"));

    private static final int MAX_TITLE_LENGTH = 120;
    private static final int MAX_DESCRIPTION_LENGTH = 2000;
    private static final int MAX_COMMENT_LENGTH = 1000;
    private static final int MAX_STATUS_COMMENT_LENGTH = 500;
    private static final int MAX_EXTRACT_TEXT_LENGTH = 5000;
    private static final int MAX_SYNC_ITEMS = 50;
    private static final int CONFIRMATION_TTL_HOURS = 24;
    private static final ZoneId BOARD_ZONE = ZoneId.of("Asia/Shanghai");

    private final WorkItemMapper workItemMapper;
    private final WorkItemCommentMapper commentMapper;
    private final UserDirectoryPort userDirectoryPort;
    private final TaskPort taskPort;
    private final ConfirmationPort confirmationPort;
    private final AuditPort auditPort;
    private final MeetingService meetingService;
    private final DocumentService documentService;
    private final ConversationMessageMapper conversationMessageMapper;

    // =====================================================================
    // 12.1 查询待办列表
    // =====================================================================

    @Override
    public PageResult<WorkItemVO> list(WorkItemListQuery query) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        if (query == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "query parameters are required");
        }
        String view = normalizeView(query.getView(), true);
        Long deptId = null;
        if ("dept".equals(view)) {
            deptId = resolveDeptScope(principal, query.getDeptId());
        } else if ("all".equals(view) && !hasAnyRole(principal, ADMIN_ROLES)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "view=all is not allowed for current user");
        }

        List<String> statuses = normalizeStatuses(query.getStatus());
        String priority = StringUtils.hasText(query.getPriority())
                ? query.getPriority().trim().toUpperCase(Locale.ROOT) : null;
        if (priority != null && !PRIORITIES.contains(priority)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "priority must be LOW, MEDIUM, HIGH or URGENT");
        }
        Long ownerId = StringUtils.hasText(query.getOwnerId()) ? parseId(query.getOwnerId(), "ownerId") : null;
        OffsetDateTime dueAfter = toUtc(query.getDueAfter());
        OffsetDateTime dueBefore = toUtc(query.getDueBefore());
        String keyword = likePattern(query.getKeyword());

        query.validate();
        String sortBy = query.requireAllowedSortBy(WORK_ITEM_SORT_FIELDS);
        if (sortBy == null) {
            sortBy = "createdAt";
        }
        String sortOrder = query.isAsc() ? "ASC" : "DESC";
        int pageSize = query.resolvedPageSize();

        WorkItemListCondition condition = new WorkItemListCondition(tenantId, view, userId, deptId, statuses,
                priority, ownerId, dueAfter, dueBefore, keyword, sortBy, sortOrder, 0, 0L);
        long total = workItemMapper.countList(condition);
        if (total <= 0) {
            return PageResult.of(List.of(), 0, query);
        }
        int pageNum = query.clampPageNum(total);
        long offset = (long) (pageNum - 1) * pageSize;
        List<WorkItem> rows = workItemMapper.selectWorkItemList(condition.withPage(pageSize, offset));
        List<WorkItemVO> list = new ArrayList<>();
        if (rows != null) {
            for (WorkItem row : rows) {
                if (row != null) {
                    list.add(toVO(row, 0));
                }
            }
        }
        return PageResult.of(list, total, pageNum, pageSize);
    }

    // =====================================================================
    // 12.2 创建待办
    // =====================================================================

    @Override
    @Transactional
    public WorkItemVO create(CreateWorkItemRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        String title = request.getTitle() == null ? "" : request.getTitle().trim();
        if (!StringUtils.hasText(title)) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "title is required");
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "title must be at most " + MAX_TITLE_LENGTH + " characters");
        }
        String description = request.getDescription() == null ? "" : request.getDescription();
        if (description.length() > MAX_DESCRIPTION_LENGTH) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "description must be at most " + MAX_DESCRIPTION_LENGTH + " characters");
        }
        String priority = StringUtils.hasText(request.getPriority())
                ? request.getPriority().trim().toUpperCase(Locale.ROOT) : "MEDIUM";
        if (!PRIORITIES.contains(priority)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "priority must be LOW, MEDIUM, HIGH or URGENT");
        }
        long ownerId = userId;
        String ownerName = resolveUserName(principal, tenantIdText);
        if (StringUtils.hasText(request.getOwnerId())) {
            long parsedOwnerId = parseId(request.getOwnerId(), "ownerId");
            UserDirectoryPort.UserInfo owner = requireActiveUser(tenantIdText, parsedOwnerId, "ownerId");
            ownerId = parsedOwnerId;
            ownerName = nullToEmpty(owner.name());
        }

        OffsetDateTime now = currentTime();
        WorkItem item = new WorkItem();
        item.setId(SnowflakeIdGenerator.nextId());
        item.setTenantId(tenantId);
        item.setTitle(title);
        item.setDescription(description);
        item.setStatus("TODO");
        item.setPriority(priority);
        item.setOwnerId(ownerId);
        item.setOwnerName(ownerName);
        item.setCreatorId(userId);
        item.setCreatorName(resolveUserName(principal, tenantIdText));
        item.setDueTime(toUtc(request.getDueTime()));
        item.setSourceType("MANUAL");
        item.setSourceId(null);
        item.setExternalTaskId("");
        item.setSyncStatus("NOT_SYNCED");
        item.setCompletedAt(null);
        item.setVersion(0);
        item.setCreatedAt(now);
        item.setUpdatedAt(now);
        item.setDeletedAt(null);
        workItemMapper.insertWorkItem(item);

        audit(principal, "work_item.create", String.valueOf(item.getId()),
                AuditOutcome.success("ownerId=" + ownerId + ",priority=" + priority));
        return toVO(item, 0);
    }

    // =====================================================================
    // 12.3 待办看板
    // =====================================================================

    @Override
    public WorkItemBoardVO board(WorkItemBoardQuery query) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String view = query == null ? "mine" : normalizeView(query.getView(), false);
        Long deptId = null;
        if ("dept".equals(view)) {
            deptId = resolveDeptScope(principal, query == null ? null : query.getDeptId());
        }

        List<WorkItem> rows = workItemMapper.selectBoardItems(
                WorkItemListCondition.board(tenantId, view, userId, deptId));
        OffsetDateTime now = currentTime();
        LocalDate today = now.atZoneSameInstant(BOARD_ZONE).toLocalDate();
        OffsetDateTime todayStart = toUtcAtZone(today.atStartOfDay(BOARD_ZONE));
        OffsetDateTime tomorrowStart = toUtcAtZone(today.plusDays(1).atStartOfDay(BOARD_ZONE));
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        OffsetDateTime weekStart = toUtcAtZone(monday.atStartOfDay(BOARD_ZONE));

        Map<String, List<WorkItemBriefVO>> grouped = new LinkedHashMap<>();
        for (String status : BOARD_STATUSES) {
            grouped.put(status, new ArrayList<>());
        }
        int total = 0;
        int dueTodayCount = 0;
        int overdueCount = 0;
        int doneThisWeekCount = 0;
        if (rows != null) {
            for (WorkItem item : rows) {
                if (item == null) {
                    continue;
                }
                total++;
                String status = nullToEmpty(item.getStatus());
                List<WorkItemBriefVO> column = grouped.get(status);
                if (column != null) {
                    column.add(toBriefVO(item));
                }
                boolean active = "TODO".equals(status) || "DOING".equals(status);
                OffsetDateTime dueTime = item.getDueTime();
                if (active && dueTime != null) {
                    if (!dueTime.isBefore(todayStart) && dueTime.isBefore(tomorrowStart)) {
                        dueTodayCount++;
                    }
                    if (dueTime.isBefore(now)) {
                        overdueCount++;
                    }
                }
                if ("DONE".equals(status) && item.getCompletedAt() != null
                        && !item.getCompletedAt().isBefore(weekStart)) {
                    doneThisWeekCount++;
                }
            }
        }

        WorkItemBoardSummaryVO summary = new WorkItemBoardSummaryVO();
        summary.setTotal(total);
        summary.setDueTodayCount(dueTodayCount);
        summary.setOverdueCount(overdueCount);
        summary.setDoneThisWeekCount(doneThisWeekCount);

        List<WorkItemBoardColumnVO> columns = new ArrayList<>();
        for (String status : BOARD_STATUSES) {
            List<WorkItemBriefVO> items = grouped.get(status);
            WorkItemBoardColumnVO column = new WorkItemBoardColumnVO();
            column.setStatus(status);
            column.setCount(items.size());
            column.setItems(items);
            columns.add(column);
        }

        WorkItemBoardVO vo = new WorkItemBoardVO();
        vo.setSummary(summary);
        vo.setColumns(columns);
        return vo;
    }

    // =====================================================================
    // 12.4 从内容提取待办（异步任务，202；不直接落库）
    // =====================================================================

    @Override
    public TaskAcceptedVO extract(ExtractWorkItemsRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        String sourceType = StringUtils.hasText(request.getSourceType())
                ? request.getSourceType().trim().toUpperCase(Locale.ROOT) : "";
        if (!SOURCE_TYPES.contains(sourceType)) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "sourceType must be TEXT, MEETING_MINUTES, DOCUMENT or CONVERSATION_MESSAGE");
        }
        String text = request.getText();
        String sourceId = request.getSourceId() == null ? "" : request.getSourceId().trim();
        if ("TEXT".equals(sourceType)) {
            if (!StringUtils.hasText(text)) {
                throw BizException.of(ErrorCode.PARAM_MISSING, "text is required when sourceType is TEXT");
            }
            if (text.length() > MAX_EXTRACT_TEXT_LENGTH) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                        "text must be at most " + MAX_EXTRACT_TEXT_LENGTH + " characters");
            }
        } else {
            if (!StringUtils.hasText(sourceId)) {
                throw BizException.of(ErrorCode.PARAM_MISSING,
                        "sourceId is required when sourceType is " + sourceType);
            }
            validateExtractSource(tenantId, userId, sourceType, sourceId);
        }

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("operation", "EXTRACT_WORK_ITEMS");
        input.put("sourceType", sourceType);
        if ("TEXT".equals(sourceType)) {
            input.put("text", text);
        } else {
            input.put("sourceId", sourceId);
        }
        String titleSource = "TEXT".equals(sourceType)
                ? truncate(text.trim(), 60)
                : sourceType + ":" + sourceId;
        TaskPort.TaskCreated task = taskPort.createTask(new TaskPort.CreateTaskCommand(
                "TASK_COLLABORATION", truncate("提取待办：" + titleSource, 128),
                tenantIdText, String.valueOf(userId), input));
        if (task == null || !StringUtils.hasText(task.taskId())) {
            throw BizException.internal("task service returned empty taskId");
        }

        audit(principal, "work_item.extract", task.taskId(),
                AuditOutcome.success("sourceType=" + sourceType + (sourceId.isEmpty() ? "" : ",sourceId=" + sourceId)));
        TaskAcceptedVO vo = new TaskAcceptedVO();
        vo.setTaskId(task.taskId());
        vo.setStatus("CREATED");
        return vo;
    }

    // =====================================================================
    // 12.5 待办详情（含 commentCount）
    // =====================================================================

    @Override
    public WorkItemVO detail(String workItemId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        WorkItem item = requireActiveItem(tenantId, workItemId);
        if (!canView(principal, String.valueOf(tenantId), item, userId)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "no access to work item: " + workItemId);
        }
        long commentCount = commentMapper.countByWorkItem(tenantId, item.getId());
        return toVO(item, (int) commentCount);
    }

    // =====================================================================
    // 12.6 修改待办（version 乐观锁；已同步飞书置 PENDING_SYNC）
    // =====================================================================

    @Override
    @Transactional
    public WorkItemVO update(String workItemId, UpdateWorkItemRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        WorkItem item = requireActiveItem(tenantId, workItemId);
        if (!canEdit(principal, tenantIdText, item, userId)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "no permission to update work item: " + workItemId);
        }
        if (request.getVersion() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "version is required");
        }
        int currentVersion = item.getVersion() == null ? 0 : item.getVersion();
        if (request.getVersion().intValue() != currentVersion) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "work item version mismatch: request " + request.getVersion() + ", current " + currentVersion);
        }

        String title = nullToEmpty(item.getTitle());
        if (request.isTitleSet()) {
            String newTitle = request.getTitle() == null ? "" : request.getTitle().trim();
            if (!StringUtils.hasText(newTitle)) {
                throw BizException.of(ErrorCode.PARAM_MISSING, "title must not be blank");
            }
            if (newTitle.length() > MAX_TITLE_LENGTH) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                        "title must be at most " + MAX_TITLE_LENGTH + " characters");
            }
            title = newTitle;
        }
        String description = nullToEmpty(item.getDescription());
        if (request.isDescriptionSet()) {
            description = request.getDescription() == null ? "" : request.getDescription();
            if (description.length() > MAX_DESCRIPTION_LENGTH) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                        "description must be at most " + MAX_DESCRIPTION_LENGTH + " characters");
            }
        }
        Long ownerId = item.getOwnerId();
        String ownerName = nullToEmpty(item.getOwnerName());
        if (request.isOwnerIdSet()) {
            if (!StringUtils.hasText(request.getOwnerId())) {
                ownerId = null;
                ownerName = "";
            } else {
                long parsedOwnerId = parseId(request.getOwnerId(), "ownerId");
                UserDirectoryPort.UserInfo owner = requireActiveUser(tenantIdText, parsedOwnerId, "ownerId");
                ownerId = parsedOwnerId;
                ownerName = nullToEmpty(owner.name());
            }
        }
        OffsetDateTime dueTime = item.getDueTime();
        if (request.isDueTimeSet()) {
            dueTime = toUtc(request.getDueTime());
        }
        String priority = nullToEmpty(item.getPriority());
        if (request.isPrioritySet()) {
            String newPriority = request.getPriority() == null ? "" : request.getPriority().trim().toUpperCase(Locale.ROOT);
            if (!PRIORITIES.contains(newPriority)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "priority must be LOW, MEDIUM, HIGH or URGENT");
            }
            priority = newPriority;
        }
        String syncStatus = nullToEmpty(item.getSyncStatus());
        if (StringUtils.hasText(item.getExternalTaskId())) {
            syncStatus = "PENDING_SYNC";
        }

        OffsetDateTime now = currentTime();
        item.setTitle(title);
        item.setDescription(description);
        item.setOwnerId(ownerId);
        item.setOwnerName(ownerName);
        item.setDueTime(dueTime);
        item.setPriority(priority);
        item.setSyncStatus(syncStatus);
        item.setUpdatedAt(now);
        item.setVersion(currentVersion + 1);
        int updated = workItemMapper.updateWithVersion(item, currentVersion);
        if (updated == 0) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "work item was modified concurrently, please reload: " + workItemId);
        }

        audit(principal, "work_item.update", String.valueOf(item.getId()),
                AuditOutcome.success("version=" + item.getVersion()));
        return toVO(item, 0);
    }

    // =====================================================================
    // 12.7 变更待办状态（流转校验；完成写 completedAt）
    // =====================================================================

    @Override
    @Transactional
    public WorkItemVO updateStatus(String workItemId, UpdateWorkItemStatusRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        WorkItem item = requireActiveItem(tenantId, workItemId);
        if (!canEdit(principal, tenantIdText, item, userId)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "no permission to update work item: " + workItemId);
        }
        if (request.getVersion() == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "version is required");
        }
        int currentVersion = item.getVersion() == null ? 0 : item.getVersion();
        if (request.getVersion().intValue() != currentVersion) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "work item version mismatch: request " + request.getVersion() + ", current " + currentVersion);
        }
        String targetStatus = StringUtils.hasText(request.getStatus())
                ? request.getStatus().trim().toUpperCase(Locale.ROOT) : "";
        if (!STATUSES.contains(targetStatus)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "status must be TODO, DOING, DONE or CANCELLED");
        }
        String currentStatus = nullToEmpty(item.getStatus());
        Set<String> allowed = ALLOWED_TRANSITIONS.getOrDefault(currentStatus, Set.of());
        if (!allowed.contains(targetStatus)) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "illegal status transition: " + currentStatus + " -> " + targetStatus);
        }
        String commentText = request.getComment() == null ? "" : request.getComment().trim();
        if (commentText.length() > MAX_STATUS_COMMENT_LENGTH) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "comment must be at most " + MAX_STATUS_COMMENT_LENGTH + " characters");
        }

        OffsetDateTime now = currentTime();
        item.setStatus(targetStatus);
        item.setCompletedAt("DONE".equals(targetStatus) ? now : null);
        if (StringUtils.hasText(item.getExternalTaskId())) {
            item.setSyncStatus("PENDING_SYNC");
        }
        item.setUpdatedAt(now);
        item.setVersion(currentVersion + 1);
        int updated = workItemMapper.updateWithVersion(item, currentVersion);
        if (updated == 0) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "work item was modified concurrently, please reload: " + workItemId);
        }
        if (StringUtils.hasText(commentText)) {
            insertComment(tenantId, item.getId(), userId, resolveUserName(principal, tenantIdText), commentText, now);
        }

        audit(principal, "work_item.status.update", String.valueOf(item.getId()),
                AuditOutcome.success("status=" + currentStatus + "->" + targetStatus + ",version=" + item.getVersion()));
        return toVO(item, 0);
    }

    // =====================================================================
    // 12.8 删除待办（逻辑删除；不自动删除飞书任务）
    // =====================================================================

    @Override
    @Transactional
    public WorkItemDeleteVO delete(String workItemId) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        long id = parseId(workItemId, "workItemId");
        WorkItem item = workItemMapper.selectAnyByIdAndTenant(id, tenantId);
        if (item == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "work item not found: " + workItemId);
        }
        boolean isCreator = item.getCreatorId() != null && item.getCreatorId() == userId;
        if (!isCreator && !hasAnyRole(principal, ADMIN_ROLES)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN,
                    "only creator or admin can delete work item: " + workItemId);
        }
        boolean externalTaskRemained = StringUtils.hasText(item.getExternalTaskId());
        if (item.getDeletedAt() == null) {
            workItemMapper.softDelete(id, tenantId, currentTime());
            audit(principal, "work_item.delete", String.valueOf(id),
                    AuditOutcome.success("externalTaskRemained=" + externalTaskRemained));
        }
        WorkItemDeleteVO vo = new WorkItemDeleteVO();
        vo.setWorkItemId(String.valueOf(id));
        vo.setDeleted(true);
        vo.setExternalTaskRemained(externalTaskRemained);
        return vo;
    }

    // =====================================================================
    // 12.9 评论列表
    // =====================================================================

    @Override
    public PageResult<WorkItemCommentVO> comments(String workItemId, PageQuery pageQuery) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        WorkItem item = requireActiveItem(tenantId, workItemId);
        if (!canView(principal, String.valueOf(tenantId), item, userId)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "no access to work item: " + workItemId);
        }
        PageQuery q = pageQuery == null ? new PageQuery() : pageQuery;
        q.validate();
        q.requireAllowedSortBy(COMMENT_SORT_FIELDS);
        boolean asc = q.isAsc();
        int pageSize = q.resolvedPageSize();

        long total = commentMapper.countByWorkItem(tenantId, item.getId());
        if (total <= 0) {
            return PageResult.of(List.of(), 0, q);
        }
        int pageNum = q.clampPageNum(total);
        long offset = (long) (pageNum - 1) * pageSize;
        List<WorkItemComment> rows = commentMapper.selectPage(tenantId, item.getId(), asc, pageSize, offset);
        List<WorkItemCommentVO> list = new ArrayList<>();
        if (rows != null) {
            for (WorkItemComment row : rows) {
                if (row != null) {
                    list.add(toCommentVO(row));
                }
            }
        }
        return PageResult.of(list, total, pageNum, pageSize);
    }

    // =====================================================================
    // 12.10 添加评论
    // =====================================================================

    @Override
    @Transactional
    public WorkItemCommentCreatedVO addComment(String workItemId, AddCommentRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        WorkItem item = requireActiveItem(tenantId, workItemId);
        if (!canView(principal, tenantIdText, item, userId)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "no access to work item: " + workItemId);
        }
        String content = request.getContent() == null ? "" : request.getContent().trim();
        if (!StringUtils.hasText(content)) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "content is required");
        }
        if (content.length() > MAX_COMMENT_LENGTH) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "content must be at most " + MAX_COMMENT_LENGTH + " characters");
        }
        OffsetDateTime now = currentTime();
        String authorName = resolveUserName(principal, tenantIdText);
        WorkItemComment comment = insertComment(tenantId, item.getId(), userId, authorName, content, now);

        audit(principal, "work_item.comment.add", String.valueOf(item.getId()),
                AuditOutcome.success("commentId=" + comment.getId()));
        WorkItemCommentCreatedVO vo = new WorkItemCommentCreatedVO();
        vo.setCommentId(String.valueOf(comment.getId()));
        vo.setWorkItemId(String.valueOf(item.getId()));
        vo.setContent(comment.getContent());
        vo.setAuthorId(String.valueOf(userId));
        vo.setAuthorName(authorName);
        vo.setCreatedAt(TimeFormat.gmt(now));
        return vo;
    }

    // =====================================================================
    // 12.11 提交待办同步（两步确认 202；只创建 WORK_ITEM_SYNC 确认单）
    // =====================================================================

    @Override
    @Transactional
    public ConfirmationRefVO sync(WorkItemSyncRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = principalTenantId(principal);
        long userId = principalUserId(principal);
        String tenantIdText = String.valueOf(tenantId);
        if (request == null) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "request body is required");
        }
        List<String> rawIds = request.getWorkItemIds();
        if (rawIds == null || rawIds.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "workItemIds is required");
        }
        if (rawIds.size() > MAX_SYNC_ITEMS) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "workItemIds must contain at most " + MAX_SYNC_ITEMS + " items");
        }
        String target = StringUtils.hasText(request.getTarget())
                ? request.getTarget().trim().toUpperCase(Locale.ROOT) : "";
        if (!"FEISHU_TASK".equals(target)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "target must be FEISHU_TASK");
        }
        LinkedHashSet<String> uniqueIds = new LinkedHashSet<>();
        for (String raw : rawIds) {
            if (!StringUtils.hasText(raw)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "workItemIds must not contain blank items");
            }
            uniqueIds.add(String.valueOf(parseId(raw, "workItemIds")));
        }

        List<String> workItemIds = new ArrayList<>(uniqueIds);
        List<Map<String, Object>> items = new ArrayList<>();
        int createCount = 0;
        int updateCount = 0;
        for (String idText : workItemIds) {
            long id = Long.parseLong(idText);
            WorkItem item = workItemMapper.selectByIdAndTenant(id, tenantId);
            if (item == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "work item not found: " + idText);
            }
            if (!canEdit(principal, tenantIdText, item, userId)) {
                throw BizException.of(ErrorCode.DATA_FORBIDDEN, "no permission to sync work item: " + idText);
            }
            boolean hasExternal = StringUtils.hasText(item.getExternalTaskId());
            String action = hasExternal ? "UPDATE" : "CREATE";
            if (hasExternal) {
                updateCount++;
            } else {
                createCount++;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("workItemId", String.valueOf(item.getId()));
            entry.put("title", nullToEmpty(item.getTitle()));
            entry.put("ownerId", item.getOwnerId() == null ? "" : String.valueOf(item.getOwnerId()));
            entry.put("ownerName", nullToEmpty(item.getOwnerName()));
            entry.put("dueTime", item.getDueTime() == null ? "" : TimeFormat.gmt(item.getDueTime()));
            entry.put("priority", nullToEmpty(item.getPriority()));
            entry.put("action", action);
            entry.put("externalTaskId", nullToEmpty(item.getExternalTaskId()));
            entry.put("syncStatus", nullToEmpty(item.getSyncStatus()));
            entry.put("version", item.getVersion() == null ? 0 : item.getVersion());
            items.add(entry);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("target", target);
        payload.put("workItemIds", workItemIds);
        payload.put("items", items);

        OffsetDateTime now = currentTime();
        OffsetDateTime expiresAt = now.plusHours(CONFIRMATION_TTL_HOURS);
        String titleText = truncate("同步待办到飞书任务（" + workItemIds.size() + " 项）", 128);
        String summaryText = truncate("将同步 " + workItemIds.size() + " 个待办到飞书任务（新建 "
                + createCount + "，更新 " + updateCount + "）", 300);

        ConfirmationPort.CreatedConfirmation created = confirmationPort.create(
                new ConfirmationPort.CreateConfirmationCommand(
                        tenantIdText, String.valueOf(userId),
                        ConfirmationConfirmationType.WORK_ITEM_SYNC,
                        titleText, summaryText, ConfirmationRiskLevel.MEDIUM,
                        payload, Set.of(), expiresAt, null, null));
        if (created == null || !StringUtils.hasText(created.confirmationId())) {
            throw BizException.internal("confirmation service returned empty confirmationId");
        }

        audit(principal, "work_item.sync.submit", truncate(String.join(",", workItemIds), 128),
                AuditOutcome.success("confirmationId=" + created.confirmationId() + ",create=" + createCount
                        + ",update=" + updateCount));
        ConfirmationRefVO vo = new ConfirmationRefVO();
        vo.setConfirmationId(created.confirmationId());
        vo.setStatus(StringUtils.hasText(created.status()) ? created.status() : "PENDING");
        vo.setExpiresAt(TimeFormat.gmt(created.expiresAt() != null ? created.expiresAt() : expiresAt));
        return vo;
    }

    // =====================================================================
    // 访问控制与校验
    // =====================================================================

    private String normalizeView(String raw, boolean allowAll) {
        String view = StringUtils.hasText(raw) ? raw.trim().toLowerCase(Locale.ROOT) : "mine";
        if ("mine".equals(view) || "dept".equals(view)) {
            return view;
        }
        if (allowAll && "all".equals(view)) {
            return view;
        }
        throw BizException.of(ErrorCode.PARAM_INVALID,
                allowAll ? "view must be mine, dept or all" : "view must be mine or dept");
    }

    /** view=dept 的部门范围：主管仅限本部门；管理员可指定 deptId，缺省取本人部门。 */
    private Long resolveDeptScope(UserPrincipal principal, String rawDeptId) {
        if (!hasAnyRole(principal, DEPT_VIEW_ROLES)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "view=dept is not allowed for current user");
        }
        Long requested = StringUtils.hasText(rawDeptId) ? parseId(rawDeptId, "deptId") : null;
        Long ownDept = parseLongOrNull(principal.deptId());
        if (hasAnyRole(principal, ADMIN_ROLES)) {
            Long effective = requested != null ? requested : ownDept;
            if (effective == null) {
                throw BizException.of(ErrorCode.DATA_FORBIDDEN, "deptId is required for view=dept");
            }
            return effective;
        }
        if (ownDept == null) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "current user has no department scope");
        }
        if (requested != null && !requested.equals(ownDept)) {
            throw BizException.of(ErrorCode.DATA_FORBIDDEN, "deptId is outside your department scope");
        }
        return ownDept;
    }

    private List<String> normalizeStatuses(List<String> rawStatuses) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (rawStatuses != null) {
            for (String raw : rawStatuses) {
                if (!StringUtils.hasText(raw)) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "status must not be blank");
                }
                String status = raw.trim().toUpperCase(Locale.ROOT);
                if (!STATUSES.contains(status)) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "status must be TODO, DOING, DONE or CANCELLED");
                }
                result.add(status);
            }
        }
        return new ArrayList<>(result);
    }

    private void validateExtractSource(long tenantId, long userId, String sourceType, String sourceId) {
        if ("MEETING_MINUTES".equals(sourceType)) {
            if (meetingService.detail(sourceId) == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "meeting not found: " + sourceId);
            }
        } else if ("DOCUMENT".equals(sourceType)) {
            if (documentService.detail(sourceId) == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "document not found: " + sourceId);
            }
        } else if ("CONVERSATION_MESSAGE".equals(sourceType)) {
            long messageId = parseId(sourceId, "sourceId");
            ConversationMessage message = conversationMessageMapper.selectById(messageId, tenantId);
            if (message == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "message not found: " + sourceId);
            }
            if (message.getUserId() == null || message.getUserId() != userId) {
                throw BizException.of(ErrorCode.DATA_FORBIDDEN, "no access to message: " + sourceId);
            }
        }
    }

    private WorkItem requireActiveItem(long tenantId, String workItemIdRaw) {
        long id = parseId(workItemIdRaw, "workItemId");
        WorkItem item = workItemMapper.selectByIdAndTenant(id, tenantId);
        if (item == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "work item not found: " + workItemIdRaw);
        }
        return item;
    }

    /** 可见：创建人、责任人、管理员、同部门主管。 */
    private boolean canView(UserPrincipal principal, String tenantIdText, WorkItem item, long userId) {
        if (item.getCreatorId() != null && item.getCreatorId() == userId) {
            return true;
        }
        if (item.getOwnerId() != null && item.getOwnerId() == userId) {
            return true;
        }
        if (hasAnyRole(principal, ADMIN_ROLES)) {
            return true;
        }
        return principal.hasRole("DEPT_MANAGER") && isInManagerDept(principal, tenantIdText, item);
    }

    /** 可修改/状态变更/同步：创建人、责任人、部门主管（授权范围内）、管理员。 */
    private boolean canEdit(UserPrincipal principal, String tenantIdText, WorkItem item, long userId) {
        return canView(principal, tenantIdText, item, userId);
    }

    private boolean isInManagerDept(UserPrincipal principal, String tenantIdText, WorkItem item) {
        Long ownDept = parseLongOrNull(principal.deptId());
        if (ownDept == null) {
            return false;
        }
        if (matchesDept(tenantIdText, item.getOwnerId(), ownDept)) {
            return true;
        }
        return item.getCreatorId() != null && !item.getCreatorId().equals(item.getOwnerId())
                && matchesDept(tenantIdText, item.getCreatorId(), ownDept);
    }

    private boolean matchesDept(String tenantIdText, Long targetUserId, Long deptId) {
        if (targetUserId == null) {
            return false;
        }
        try {
            return userDirectoryPort.findById(tenantIdText, String.valueOf(targetUserId))
                    .map(UserDirectoryPort.UserInfo::deptId)
                    .map(WorkItemServiceImpl::parseLongOrNull)
                    .filter(deptId::equals)
                    .isPresent();
        } catch (Exception e) {
            return false;
        }
    }

    private UserDirectoryPort.UserInfo requireActiveUser(String tenantIdText, long userId, String field) {
        UserDirectoryPort.UserInfo user = userDirectoryPort.findById(tenantIdText, String.valueOf(userId))
                .orElseThrow(() -> BizException.of(ErrorCode.PARAM_INVALID, "unknown " + field + ": " + userId));
        if (StringUtils.hasText(user.status()) && !"ACTIVE".equalsIgnoreCase(user.status())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, field + " is not an active user: " + userId);
        }
        return user;
    }

    // =====================================================================
    // VO 映射与通用工具
    // =====================================================================

    private WorkItemComment insertComment(long tenantId, long workItemId, long authorId,
                                          String authorName, String content, OffsetDateTime now) {
        WorkItemComment comment = new WorkItemComment();
        comment.setId(SnowflakeIdGenerator.nextId());
        comment.setTenantId(tenantId);
        comment.setWorkItemId(workItemId);
        comment.setAuthorId(authorId);
        comment.setAuthorName(authorName);
        comment.setContent(content);
        comment.setCreatedAt(now);
        comment.setDeletedAt(null);
        commentMapper.insertComment(comment);
        return comment;
    }

    private WorkItemVO toVO(WorkItem item, int commentCount) {
        WorkItemVO vo = new WorkItemVO();
        vo.setWorkItemId(String.valueOf(item.getId()));
        vo.setTitle(nullToEmpty(item.getTitle()));
        vo.setDescription(nullToEmpty(item.getDescription()));
        vo.setStatus(nullToEmpty(item.getStatus()));
        vo.setPriority(nullToEmpty(item.getPriority()));
        vo.setOwnerId(item.getOwnerId() == null ? "" : String.valueOf(item.getOwnerId()));
        vo.setOwnerName(nullToEmpty(item.getOwnerName()));
        vo.setCreatorId(item.getCreatorId() == null ? "" : String.valueOf(item.getCreatorId()));
        vo.setCreatorName(nullToEmpty(item.getCreatorName()));
        vo.setDueTime(item.getDueTime() == null ? "" : TimeFormat.gmt(item.getDueTime()));
        vo.setSourceType(nullToEmpty(item.getSourceType()));
        vo.setSourceId(item.getSourceId() == null ? "" : String.valueOf(item.getSourceId()));
        vo.setExternalTaskId(nullToEmpty(item.getExternalTaskId()));
        vo.setSyncStatus(nullToEmpty(item.getSyncStatus()));
        vo.setVersion(item.getVersion() == null ? 0 : item.getVersion());
        vo.setCompletedAt(item.getCompletedAt() == null ? "" : TimeFormat.gmt(item.getCompletedAt()));
        vo.setCreatedAt(item.getCreatedAt() == null ? "" : TimeFormat.gmt(item.getCreatedAt()));
        vo.setUpdatedAt(item.getUpdatedAt() == null ? "" : TimeFormat.gmt(item.getUpdatedAt()));
        vo.setCommentCount(commentCount);
        return vo;
    }

    private WorkItemBriefVO toBriefVO(WorkItem item) {
        WorkItemBriefVO vo = new WorkItemBriefVO();
        vo.setWorkItemId(String.valueOf(item.getId()));
        vo.setTitle(nullToEmpty(item.getTitle()));
        vo.setStatus(nullToEmpty(item.getStatus()));
        vo.setPriority(nullToEmpty(item.getPriority()));
        vo.setOwnerId(item.getOwnerId() == null ? "" : String.valueOf(item.getOwnerId()));
        vo.setOwnerName(nullToEmpty(item.getOwnerName()));
        vo.setDueTime(item.getDueTime() == null ? "" : TimeFormat.gmt(item.getDueTime()));
        vo.setSyncStatus(nullToEmpty(item.getSyncStatus()));
        return vo;
    }

    private WorkItemCommentVO toCommentVO(WorkItemComment comment) {
        WorkItemCommentVO vo = new WorkItemCommentVO();
        vo.setCommentId(String.valueOf(comment.getId()));
        vo.setContent(nullToEmpty(comment.getContent()));
        vo.setAuthorId(comment.getAuthorId() == null ? "" : String.valueOf(comment.getAuthorId()));
        vo.setAuthorName(nullToEmpty(comment.getAuthorName()));
        vo.setAvatarUrl("");
        vo.setCreatedAt(comment.getCreatedAt() == null ? "" : TimeFormat.gmt(comment.getCreatedAt()));
        return vo;
    }

    protected OffsetDateTime currentTime() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static long principalUserId(UserPrincipal principal) {
        try {
            return Long.parseLong(principal.userId().trim());
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INVALID_TOKEN, "invalid userId in token: " + principal.userId());
        }
    }

    private static long principalTenantId(UserPrincipal principal) {
        try {
            return Long.parseLong(principal.tenantId().trim());
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INVALID_TOKEN, "invalid tenantId in token: " + principal.tenantId());
        }
    }

    private static long parseId(String raw, String field) {
        Long id = parseOptionalId(raw, field);
        if (id == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, field + " is required");
        }
        return id;
    }

    private static Long parseOptionalId(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, field + " must be a numeric id: " + raw);
        }
    }

    private static Long parseLongOrNull(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static OffsetDateTime toUtc(LocalDateTime value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    private static OffsetDateTime toUtcAtZone(ZonedDateTime zonedDateTime) {
        return zonedDateTime.withZoneSameInstant(ZoneOffset.UTC).toOffsetDateTime();
    }

    /** ILIKE 模糊匹配模式：转义 % _ ! 后两端加 %（配合 SQL 的 ESCAPE '!'）。 */
    private static String likePattern(String keyword) {
        if (!StringUtils.hasText(keyword)) {
            return null;
        }
        String escaped = keyword.trim()
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static boolean hasAnyRole(UserPrincipal principal, Set<String> roles) {
        if (principal == null || principal.roles() == null) {
            return false;
        }
        for (String role : principal.roles()) {
            if (roles.contains(role)) {
                return true;
            }
        }
        return false;
    }

    private String resolveUserName(UserPrincipal principal, String tenantIdText) {
        if (StringUtils.hasText(principal.name())) {
            return principal.name().trim();
        }
        try {
            return userDirectoryPort.findById(tenantIdText, principal.userId())
                    .map(UserDirectoryPort.UserInfo::name)
                    .filter(StringUtils::hasText)
                    .orElse(principal.userId());
        } catch (Exception e) {
            return principal.userId();
        }
    }

    private void audit(UserPrincipal principal, String action, String resourceId, AuditOutcome outcome) {
        try {
            auditPort.record(new AuditPort.AuditEvent(principal.tenantId(), principal.userId(),
                    action, "WORK_ITEM", resourceId, outcome.result(), outcome.detail()));
        } catch (Exception e) {
            log.warn("failed to write audit log: action={}, resourceId={}, error={}", action, resourceId, e.getMessage());
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
