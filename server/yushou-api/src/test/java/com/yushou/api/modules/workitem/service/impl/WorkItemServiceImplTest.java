package com.yushou.api.modules.workitem.service.impl;

import com.yushou.api.document.dto.DocumentView;
import com.yushou.api.document.service.DocumentService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.AuditPort;
import com.yushou.api.modules.common.port.ConfirmationPort;
import com.yushou.api.modules.common.port.TaskPort;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.common.vo.TaskAcceptedVO;
import com.yushou.api.modules.meeting.service.MeetingService;
import com.yushou.api.modules.meeting.vo.MeetingVO;
import com.yushou.api.modules.workitem.dto.AddCommentRequest;
import com.yushou.api.modules.workitem.dto.CreateWorkItemRequest;
import com.yushou.api.modules.workitem.dto.ExtractWorkItemsRequest;
import com.yushou.api.modules.workitem.dto.UpdateWorkItemRequest;
import com.yushou.api.modules.workitem.dto.UpdateWorkItemStatusRequest;
import com.yushou.api.modules.workitem.dto.WorkItemBoardQuery;
import com.yushou.api.modules.workitem.dto.WorkItemListQuery;
import com.yushou.api.modules.workitem.dto.WorkItemSyncRequest;
import com.yushou.api.modules.workitem.vo.WorkItemBoardColumnVO;
import com.yushou.api.modules.workitem.vo.WorkItemBoardVO;
import com.yushou.api.modules.workitem.vo.WorkItemCommentCreatedVO;
import com.yushou.api.modules.workitem.vo.WorkItemCommentVO;
import com.yushou.api.modules.workitem.vo.WorkItemDeleteVO;
import com.yushou.api.modules.workitem.vo.WorkItemVO;
import com.yushou.api.support.RoleBasedDataScope;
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
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 第十二章任务协同（12.1~12.11）业务单测：Mapper 与外部端口（UserDirectoryPort / TaskPort /
 * ConfirmationPort / AuditPort / MeetingService / DocumentService / ConversationMessageMapper）
 * 全部 Mockito 桩，覆盖数据范围与权限口径、创建默认值、看板统计、异步提取来源校验、
 * 乐观锁与 presence 更新、状态流转、逻辑删除幂等、评论分页与确认单载荷。
 */
class WorkItemServiceImplTest {

    private static final long TENANT_ID = 1938471029384750000L;
    private static final long USER_ID = 1938471029384751001L;
    private static final long MGR_ID = 1938471029384751002L;
    private static final long ADMIN_ID = 1938471029384751003L;
    private static final long OTHER_ID = 1938471029384751099L;
    private static final long OUTSIDER_ID = 1938471029384751097L;
    private static final long DISABLED_ID = 1938471029384751098L;
    private static final String TENANT = String.valueOf(TENANT_ID);
    private static final String USER = String.valueOf(USER_ID);
    private static final String MGR = String.valueOf(MGR_ID);
    private static final String ADMIN = String.valueOf(ADMIN_ID);
    private static final String OTHER = String.valueOf(OTHER_ID);
    private static final String OUTSIDER = String.valueOf(OUTSIDER_ID);
    private static final String DISABLED = String.valueOf(DISABLED_ID);
    private static final String DEPT_A = "9001";
    private static final String DEPT_B = "9002";
    private static final long ITEM_ID = 1938471029384755001L;
    private static final long ITEM2_ID = 1938471029384755002L;
    private static final String ITEM = String.valueOf(ITEM_ID);
    private static final String ITEM2 = String.valueOf(ITEM2_ID);

    /** 固定当前时刻：2026-12-25 14:00:00（Asia/Shanghai，周五），即 06:00 UTC */
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 25, 6, 0, 0, 0, ZoneOffset.UTC);

    private WorkItemMapper workItemMapper;
    private WorkItemCommentMapper commentMapper;
    private UserDirectoryPort userDirectoryPort;
    private TaskPort taskPort;
    private ConfirmationPort confirmationPort;
    private AuditPort auditPort;
    private MeetingService meetingService;
    private DocumentService documentService;
    private ConversationMessageMapper conversationMessageMapper;
    private WorkItemServiceImpl service;

    @BeforeEach
    void setUp() {
        workItemMapper = mock(WorkItemMapper.class);
        commentMapper = mock(WorkItemCommentMapper.class);
        userDirectoryPort = mock(UserDirectoryPort.class);
        taskPort = mock(TaskPort.class);
        confirmationPort = mock(ConfirmationPort.class);
        auditPort = mock(AuditPort.class);
        meetingService = mock(MeetingService.class);
        documentService = mock(DocumentService.class);
        conversationMessageMapper = mock(ConversationMessageMapper.class);
        service = spy(new WorkItemServiceImpl(workItemMapper, commentMapper, userDirectoryPort, taskPort,
                confirmationPort, auditPort, meetingService, documentService, conversationMessageMapper,
                new RoleBasedDataScope()));
        doReturn(NOW).when(service).currentTime();
        loginAs(USER, DEPT_A, "EMPLOYEE");
        when(workItemMapper.insertWorkItem(any())).thenReturn(1);
        when(workItemMapper.updateWithVersion(any(), anyInt())).thenReturn(1);
        when(commentMapper.insertComment(any())).thenReturn(1);
        when(taskPort.createTask(any())).thenReturn(new TaskPort.TaskCreated("task-1", "CREATED"));
        when(confirmationPort.create(any())).thenReturn(
                new ConfirmationPort.CreatedConfirmation("conf-1", "PENDING", NOW.plusHours(24)));
        stubUsers();
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    // =====================================================================
    // 12.1 查询待办列表
    // =====================================================================

    @Test
    void listDefaultsToMineAndMapsFilters() {
        WorkItemListQuery query = new WorkItemListQuery();
        query.setStatus(new ArrayList<>(List.of("TODO", "DOING", "TODO")));
        query.setPriority("high");
        query.setOwnerId(OTHER);
        query.setDueBefore(LocalDateTime.of(2026, 12, 31, 10, 0));
        query.setKeyword("  100%_! ");
        OffsetDateTime dueBefore = OffsetDateTime.of(2026, 12, 31, 10, 0, 0, 0, ZoneOffset.UTC);
        ArgumentCaptor<WorkItemListCondition> countCaptor = ArgumentCaptor.forClass(WorkItemListCondition.class);
        when(workItemMapper.countList(countCaptor.capture())).thenReturn(2L);
        when(workItemMapper.selectWorkItemList(any()))
                .thenReturn(List.of(item(ITEM_ID, "TODO"), item(ITEM2_ID, "DOING")));

        PageResult<WorkItemVO> result = service.list(query);

        assertThat(result.getTotal()).isEqualTo(2L);
        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(20);
        assertThat(result.getList()).extracting(WorkItemVO::getWorkItemId).containsExactly(ITEM, ITEM2);
        WorkItemVO first = result.getList().get(0);
        assertThat(first.getTitle()).isEqualTo("写周报");
        assertThat(first.getOwnerId()).isEqualTo(USER);
        assertThat(first.getOwnerName()).isEqualTo("张三");
        assertThat(first.getCreatedAt()).isEqualTo("2026-12-24 06:00:00");
        assertThat(first.getDueTime()).isEmpty();
        assertThat(first.getCommentCount()).isZero();

        ArgumentCaptor<WorkItemListCondition> pageCaptor = ArgumentCaptor.forClass(WorkItemListCondition.class);
        verify(workItemMapper).selectWorkItemList(pageCaptor.capture());
        WorkItemListCondition countCondition = countCaptor.getValue();
        assertThat(countCondition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(countCondition.view()).isEqualTo("mine");
        assertThat(countCondition.userId()).isEqualTo(USER_ID);
        assertThat(countCondition.deptId()).isNull();
        assertThat(countCondition.statuses()).containsExactly("TODO", "DOING");
        assertThat(countCondition.priority()).isEqualTo("HIGH");
        assertThat(countCondition.ownerId()).isEqualTo(OTHER_ID);
        assertThat(countCondition.dueBefore()).isEqualTo(dueBefore);
        assertThat(countCondition.keyword()).isEqualTo("%100!%!_!!%");
        WorkItemListCondition pageCondition = pageCaptor.getValue();
        assertThat(pageCondition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(pageCondition.view()).isEqualTo("mine");
        assertThat(pageCondition.sortBy()).isEqualTo("createdAt");
        assertThat(pageCondition.sortOrder()).isEqualTo("DESC");
        assertThat(pageCondition.limit()).isEqualTo(20);
        assertThat(pageCondition.offset()).isEqualTo(0L);
    }

    @Test
    void listMapsDueAfterFilterToUtcCondition() {
        WorkItemListQuery query = new WorkItemListQuery();
        query.setDueAfter(LocalDateTime.of(2026, 12, 28, 0, 0));
        query.setDueBefore(LocalDateTime.of(2026, 12, 31, 10, 0));
        ArgumentCaptor<WorkItemListCondition> countCaptor = ArgumentCaptor.forClass(WorkItemListCondition.class);
        when(workItemMapper.countList(countCaptor.capture())).thenReturn(0L);

        service.list(query);

        WorkItemListCondition condition = countCaptor.getValue();
        assertThat(condition.dueAfter())
                .isEqualTo(OffsetDateTime.of(2026, 12, 28, 0, 0, 0, 0, ZoneOffset.UTC));
        assertThat(condition.dueBefore())
                .isEqualTo(OffsetDateTime.of(2026, 12, 31, 10, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    void listSortAndClampPage() {
        WorkItemListQuery query = new WorkItemListQuery();
        query.setPageNum(9);
        query.setPageSize(10);
        query.setSortBy("dueTime");
        query.setSortOrder("ASC");
        when(workItemMapper.countList(any())).thenReturn(25L);
        when(workItemMapper.selectWorkItemList(any())).thenReturn(List.of(item(ITEM_ID, "TODO")));

        PageResult<WorkItemVO> result = service.list(query);

        assertThat(result.getPageNum()).isEqualTo(3);
        assertThat(result.getTotal()).isEqualTo(25L);
        assertThat(result.getList()).hasSize(1);
        ArgumentCaptor<WorkItemListCondition> pageCaptor = ArgumentCaptor.forClass(WorkItemListCondition.class);
        verify(workItemMapper).selectWorkItemList(pageCaptor.capture());
        WorkItemListCondition pageCondition = pageCaptor.getValue();
        assertThat(pageCondition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(pageCondition.view()).isEqualTo("mine");
        assertThat(pageCondition.userId()).isEqualTo(USER_ID);
        assertThat(pageCondition.deptId()).isNull();
        assertThat(pageCondition.sortBy()).isEqualTo("dueTime");
        assertThat(pageCondition.sortOrder()).isEqualTo("ASC");
        assertThat(pageCondition.limit()).isEqualTo(10);
        assertThat(pageCondition.offset()).isEqualTo(20L);
    }

    @Test
    void listReturnsEmptyWhenTotalIsZero() {
        WorkItemListQuery query = new WorkItemListQuery();
        when(workItemMapper.countList(any())).thenReturn(0L);

        PageResult<WorkItemVO> result = service.list(query);

        assertThat(result.getTotal()).isZero();
        assertThat(result.getList()).isEmpty();
        verify(workItemMapper, never()).selectWorkItemList(any());
    }

    @Test
    void listRejectsAllViewForEmployee() {
        WorkItemListQuery query = new WorkItemListQuery();
        query.setView("all");
        assertBiz(() -> service.list(query), "A0302");
        verifyNoInteractions(workItemMapper);
    }

    @Test
    void listAllViewAllowedForAdmin() {
        loginAs(ADMIN, DEPT_A, "PLATFORM_ADMIN");
        WorkItemListQuery query = new WorkItemListQuery();
        query.setView("all");
        when(workItemMapper.countList(any())).thenReturn(0L);

        PageResult<WorkItemVO> result = service.list(query);

        assertThat(result.getTotal()).isZero();
        ArgumentCaptor<WorkItemListCondition> countCaptor = ArgumentCaptor.forClass(WorkItemListCondition.class);
        verify(workItemMapper).countList(countCaptor.capture());
        WorkItemListCondition condition = countCaptor.getValue();
        assertThat(condition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(condition.view()).isEqualTo("all");
        assertThat(condition.userId()).isEqualTo(ADMIN_ID);
        assertThat(condition.deptId()).isNull();
    }

    @Test
    void listDeptViewForManagerScopesToOwnDept() {
        loginAs(MGR, DEPT_A, "DEPT_MANAGER");
        WorkItemListQuery query = new WorkItemListQuery();
        query.setView("dept");
        when(workItemMapper.countList(any())).thenReturn(0L);

        service.list(query);

        ArgumentCaptor<WorkItemListCondition> countCaptor = ArgumentCaptor.forClass(WorkItemListCondition.class);
        verify(workItemMapper).countList(countCaptor.capture());
        WorkItemListCondition condition = countCaptor.getValue();
        assertThat(condition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(condition.view()).isEqualTo("dept");
        assertThat(condition.userId()).isEqualTo(MGR_ID);
        assertThat(condition.deptId()).isEqualTo(9001L);
    }

    @Test
    void listDeptViewRejectsOtherDeptForManager() {
        loginAs(MGR, DEPT_A, "DEPT_MANAGER");
        WorkItemListQuery query = new WorkItemListQuery();
        query.setView("dept");
        query.setDeptId(DEPT_B);
        assertBiz(() -> service.list(query), "A0302");
        verifyNoInteractions(workItemMapper);
    }

    @Test
    void listDeptViewRequiresRoleAndScope() {
        WorkItemListQuery query = new WorkItemListQuery();
        query.setView("dept");
        assertBiz(() -> service.list(query), "A0302");

        loginAs(MGR, "", "DEPT_MANAGER");
        assertBiz(() -> service.list(query), "A0302");

        loginAs(ADMIN, "", "PLATFORM_ADMIN");
        assertBiz(() -> service.list(query), "A0302");

        loginAs(ADMIN, DEPT_A, "PLATFORM_ADMIN");
        when(workItemMapper.countList(any())).thenReturn(0L);
        WorkItemListQuery withDept = new WorkItemListQuery();
        withDept.setView("dept");
        withDept.setDeptId(DEPT_B);
        service.list(withDept);
        ArgumentCaptor<WorkItemListCondition> countCaptor = ArgumentCaptor.forClass(WorkItemListCondition.class);
        verify(workItemMapper).countList(countCaptor.capture());
        WorkItemListCondition condition = countCaptor.getValue();
        assertThat(condition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(condition.view()).isEqualTo("dept");
        assertThat(condition.userId()).isEqualTo(ADMIN_ID);
        assertThat(condition.deptId()).isEqualTo(9002L);
    }

    @Test
    void listValidatesQueryParameters() {
        WorkItemListQuery invalidStatus = new WorkItemListQuery();
        invalidStatus.setStatus(new ArrayList<>(List.of("ARCHIVED")));
        assertBiz(() -> service.list(invalidStatus), "A0402");

        WorkItemListQuery blankStatus = new WorkItemListQuery();
        blankStatus.setStatus(new ArrayList<>(List.of(" ")));
        assertBiz(() -> service.list(blankStatus), "A0402");

        WorkItemListQuery invalidPriority = new WorkItemListQuery();
        invalidPriority.setPriority("CRITICAL");
        assertBiz(() -> service.list(invalidPriority), "A0402");

        WorkItemListQuery invalidOwner = new WorkItemListQuery();
        invalidOwner.setOwnerId("abc");
        assertBiz(() -> service.list(invalidOwner), "A0402");

        WorkItemListQuery invalidView = new WorkItemListQuery();
        invalidView.setView("company");
        assertBiz(() -> service.list(invalidView), "A0402");

        WorkItemListQuery invalidSort = new WorkItemListQuery();
        invalidSort.setSortBy("priority");
        assertBiz(() -> service.list(invalidSort), "A0402");

        WorkItemListQuery invalidOrder = new WorkItemListQuery();
        invalidOrder.setSortOrder("RANDOM");
        assertBiz(() -> service.list(invalidOrder), "A0402");

        WorkItemListQuery tooLarge = new WorkItemListQuery();
        tooLarge.setPageSize(101);
        assertBiz(() -> service.list(tooLarge), "A0403");

        assertBiz(() -> service.list(null), "A0401");
        verifyNoInteractions(workItemMapper);
    }

    // =====================================================================
    // 12.2 创建待办
    // =====================================================================

    @Test
    void createDefaultsToCurrentUserAndManualSource() {
        CreateWorkItemRequest request = new CreateWorkItemRequest();
        request.setTitle("  写周报  ");
        request.setDueTime(LocalDateTime.of(2026, 12, 31, 10, 0));

        WorkItemVO vo = service.create(request);

        ArgumentCaptor<WorkItem> captor = ArgumentCaptor.forClass(WorkItem.class);
        verify(workItemMapper).insertWorkItem(captor.capture());
        WorkItem saved = captor.getValue();
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(saved.getTitle()).isEqualTo("写周报");
        assertThat(saved.getDescription()).isEmpty();
        assertThat(saved.getStatus()).isEqualTo("TODO");
        assertThat(saved.getPriority()).isEqualTo("MEDIUM");
        assertThat(saved.getOwnerId()).isEqualTo(USER_ID);
        assertThat(saved.getOwnerName()).isEqualTo("张三");
        assertThat(saved.getCreatorId()).isEqualTo(USER_ID);
        assertThat(saved.getCreatorName()).isEqualTo("张三");
        assertThat(saved.getDueTime()).isEqualTo(OffsetDateTime.of(2026, 12, 31, 10, 0, 0, 0, ZoneOffset.UTC));
        assertThat(saved.getSourceType()).isEqualTo("MANUAL");
        assertThat(saved.getSourceId()).isNull();
        assertThat(saved.getExternalTaskId()).isEmpty();
        assertThat(saved.getSyncStatus()).isEqualTo("NOT_SYNCED");
        assertThat(saved.getCompletedAt()).isNull();
        assertThat(saved.getVersion()).isZero();
        assertThat(saved.getCreatedAt()).isEqualTo(NOW);
        assertThat(saved.getUpdatedAt()).isEqualTo(NOW);
        assertThat(saved.getDeletedAt()).isNull();

        assertThat(vo.getWorkItemId()).isEqualTo(String.valueOf(saved.getId()));
        assertThat(vo.getTitle()).isEqualTo("写周报");
        assertThat(vo.getStatus()).isEqualTo("TODO");
        assertThat(vo.getPriority()).isEqualTo("MEDIUM");
        assertThat(vo.getOwnerId()).isEqualTo(USER);
        assertThat(vo.getDueTime()).isEqualTo("2026-12-31 10:00:00");
        assertThat(vo.getCreatedAt()).isEqualTo("2026-12-25 06:00:00");
        assertThat(vo.getVersion()).isZero();
        verify(auditPort).record(new AuditPort.AuditEvent(TENANT, USER, "work_item.create",
                "WORK_ITEM", String.valueOf(saved.getId()), "SUCCESS", "ownerId=" + USER_ID + ",priority=MEDIUM"));
    }

    @Test
    void createAssignsOwnerFromDirectory() {
        CreateWorkItemRequest request = new CreateWorkItemRequest();
        request.setTitle("评审方案");
        request.setDescription("带上原型");
        request.setOwnerId(OTHER);
        request.setPriority("urgent");

        WorkItemVO vo = service.create(request);

        assertThat(vo.getOwnerId()).isEqualTo(OTHER);
        assertThat(vo.getOwnerName()).isEqualTo("李四");
        assertThat(vo.getPriority()).isEqualTo("URGENT");
        assertThat(vo.getDescription()).isEqualTo("带上原型");
    }

    @Test
    void createRejectsUnknownOrDisabledOwner() {
        CreateWorkItemRequest unknown = new CreateWorkItemRequest();
        unknown.setTitle("x");
        unknown.setOwnerId("999999");
        assertBiz(() -> service.create(unknown), "A0402");

        CreateWorkItemRequest disabled = new CreateWorkItemRequest();
        disabled.setTitle("x");
        disabled.setOwnerId(DISABLED);
        assertBiz(() -> service.create(disabled), "A0402");

        CreateWorkItemRequest badId = new CreateWorkItemRequest();
        badId.setTitle("x");
        badId.setOwnerId("abc");
        assertBiz(() -> service.create(badId), "A0402");
        verify(workItemMapper, never()).insertWorkItem(any());
    }

    @Test
    void createValidatesTitleDescriptionAndPriority() {
        CreateWorkItemRequest blank = new CreateWorkItemRequest();
        blank.setTitle("   ");
        assertBiz(() -> service.create(blank), "A0401");

        CreateWorkItemRequest longTitle = new CreateWorkItemRequest();
        longTitle.setTitle("a".repeat(121));
        assertBiz(() -> service.create(longTitle), "A0403");

        CreateWorkItemRequest longDesc = new CreateWorkItemRequest();
        longDesc.setTitle("ok");
        longDesc.setDescription("b".repeat(2001));
        assertBiz(() -> service.create(longDesc), "A0403");

        CreateWorkItemRequest badPriority = new CreateWorkItemRequest();
        badPriority.setTitle("ok");
        badPriority.setPriority("CRITICAL");
        assertBiz(() -> service.create(badPriority), "A0402");

        assertBiz(() -> service.create(null), "A0401");
        verify(workItemMapper, never()).insertWorkItem(any());
    }

    // =====================================================================
    // 12.3 待办看板
    // =====================================================================

    @Test
    void boardGroupsColumnsAndComputesSummary() {
        WorkItem dueToday = item(ITEM_ID, "TODO");
        dueToday.setDueTime(NOW.plusHours(2));
        WorkItem overdue = item(ITEM2_ID, "DOING");
        overdue.setDueTime(NOW.minusDays(1));
        WorkItem doneThisWeek = item(1938471029384755003L, "DONE");
        doneThisWeek.setCompletedAt(NOW.minusHours(1));
        WorkItem doneLongAgo = item(1938471029384755004L, "DONE");
        doneLongAgo.setCompletedAt(NOW.minusDays(10));
        WorkItem overdueToday = item(1938471029384755005L, "TODO");
        overdueToday.setDueTime(NOW.minusHours(1));
        when(workItemMapper.selectBoardItems(any())).thenReturn(List.of(dueToday, overdue, doneThisWeek, doneLongAgo, overdueToday));

        WorkItemBoardVO vo = service.board(new WorkItemBoardQuery());

        assertThat(vo.getSummary().getTotal()).isEqualTo(5);
        assertThat(vo.getSummary().getDueTodayCount()).isEqualTo(2);
        assertThat(vo.getSummary().getOverdueCount()).isEqualTo(2);
        assertThat(vo.getSummary().getDoneThisWeekCount()).isEqualTo(1);
        assertThat(vo.getColumns()).extracting(WorkItemBoardColumnVO::getStatus)
                .containsExactly("TODO", "DOING", "DONE");
        assertThat(vo.getColumns().get(0).getCount()).isEqualTo(2);
        assertThat(vo.getColumns().get(1).getCount()).isEqualTo(1);
        assertThat(vo.getColumns().get(2).getCount()).isEqualTo(2);
        assertThat(vo.getColumns().get(0).getItems()).extracting("workItemId")
                .containsExactly(String.valueOf(ITEM_ID), "1938471029384755005");
        assertThat(vo.getColumns().get(0).getItems().get(0).getDueTime()).isEqualTo("2026-12-25 08:00:00");
    }

    @Test
    void boardDefaultsToMineWhenQueryIsNull() {
        when(workItemMapper.selectBoardItems(any())).thenReturn(List.of());

        WorkItemBoardVO vo = service.board(null);

        assertThat(vo.getSummary().getTotal()).isZero();
        assertThat(vo.getColumns()).extracting(WorkItemBoardColumnVO::getCount).containsExactly(0, 0, 0);
        verify(workItemMapper).selectBoardItems(WorkItemListCondition.board(TENANT_ID, "mine", USER_ID, null));
    }

    @Test
    void boardDeptViewUsesManagerScope() {
        loginAs(MGR, DEPT_A, "DEPT_MANAGER");
        when(workItemMapper.selectBoardItems(any())).thenReturn(List.of());
        WorkItemBoardQuery query = new WorkItemBoardQuery();
        query.setView("dept");

        service.board(query);

        verify(workItemMapper).selectBoardItems(WorkItemListCondition.board(TENANT_ID, "dept", MGR_ID, 9001L));
    }

    @Test
    void boardRejectsInvalidViewAndForbiddenDeptView() {
        WorkItemBoardQuery all = new WorkItemBoardQuery();
        all.setView("all");
        assertBiz(() -> service.board(all), "A0402");

        WorkItemBoardQuery dept = new WorkItemBoardQuery();
        dept.setView("dept");
        assertBiz(() -> service.board(dept), "A0302");
        verifyNoInteractions(workItemMapper);
    }

    // =====================================================================
    // 12.4 从内容提取待办
    // =====================================================================

    @Test
    void extractTextCreatesCollaborationTask() {
        ExtractWorkItemsRequest request = new ExtractWorkItemsRequest();
        request.setSourceType("TEXT");
        request.setText("  下周完成需求评审并同步排期  ");

        TaskAcceptedVO vo = service.extract(request);

        assertThat(vo.getTaskId()).isEqualTo("task-1");
        assertThat(vo.getStatus()).isEqualTo("CREATED");
        ArgumentCaptor<TaskPort.CreateTaskCommand> captor = ArgumentCaptor.forClass(TaskPort.CreateTaskCommand.class);
        verify(taskPort).createTask(captor.capture());
        TaskPort.CreateTaskCommand cmd = captor.getValue();
        assertThat(cmd.scene()).isEqualTo("TASK_COLLABORATION");
        assertThat(cmd.title()).startsWith("提取待办：");
        assertThat(cmd.tenantId()).isEqualTo(TENANT);
        assertThat(cmd.userId()).isEqualTo(USER);
        assertThat(cmd.input()).containsEntry("operation", "EXTRACT_WORK_ITEMS")
                .containsEntry("sourceType", "TEXT")
                .containsEntry("text", "  下周完成需求评审并同步排期  ");
        verify(workItemMapper, never()).insertWorkItem(any());
        verify(auditPort).record(new AuditPort.AuditEvent(TENANT, USER, "work_item.extract",
                "WORK_ITEM", "task-1", "SUCCESS", "sourceType=TEXT"));
    }

    @Test
    void extractValidatesSourceTypeAndText() {
        ExtractWorkItemsRequest badType = new ExtractWorkItemsRequest();
        badType.setSourceType("AUDIO");
        assertBiz(() -> service.extract(badType), "A0402");

        ExtractWorkItemsRequest blankText = new ExtractWorkItemsRequest();
        blankText.setSourceType("TEXT");
        blankText.setText("   ");
        assertBiz(() -> service.extract(blankText), "A0401");

        ExtractWorkItemsRequest longText = new ExtractWorkItemsRequest();
        longText.setSourceType("TEXT");
        longText.setText("a".repeat(5001));
        assertBiz(() -> service.extract(longText), "A0403");

        ExtractWorkItemsRequest missingSourceId = new ExtractWorkItemsRequest();
        missingSourceId.setSourceType("DOCUMENT");
        assertBiz(() -> service.extract(missingSourceId), "A0401");

        assertBiz(() -> service.extract(null), "A0401");
        verifyNoInteractions(taskPort);
    }

    @Test
    void extractMeetingMinutesChecksMeetingExists() {
        when(meetingService.detail("m-1")).thenReturn(mock(MeetingVO.class));
        ExtractWorkItemsRequest ok = new ExtractWorkItemsRequest();
        ok.setSourceType("MEETING_MINUTES");
        ok.setSourceId("m-1");

        TaskAcceptedVO vo = service.extract(ok);

        assertThat(vo.getTaskId()).isEqualTo("task-1");
        ArgumentCaptor<TaskPort.CreateTaskCommand> captor = ArgumentCaptor.forClass(TaskPort.CreateTaskCommand.class);
        verify(taskPort).createTask(captor.capture());
        assertThat(captor.getValue().input()).containsEntry("sourceType", "MEETING_MINUTES")
                .containsEntry("sourceId", "m-1")
                .doesNotContainKey("text");

        when(meetingService.detail("m-404")).thenReturn(null);
        ExtractWorkItemsRequest missing = new ExtractWorkItemsRequest();
        missing.setSourceType("MEETING_MINUTES");
        missing.setSourceId("m-404");
        assertBiz(() -> service.extract(missing), "A0420");
    }

    @Test
    void extractDocumentChecksDocumentExists() {
        DocumentView view = new DocumentView("d-1", "合同", "f-1", "pdf", 1L, "INTERNAL", "DONE",
                Map.of(), "DONE", 1, 1, List.of(), USER, "张三", 1, "", "", "");
        when(documentService.detail("d-1")).thenReturn(view);
        ExtractWorkItemsRequest ok = new ExtractWorkItemsRequest();
        ok.setSourceType("DOCUMENT");
        ok.setSourceId("d-1");
        assertThat(service.extract(ok).getTaskId()).isEqualTo("task-1");

        when(documentService.detail("d-404")).thenReturn(null);
        ExtractWorkItemsRequest missing = new ExtractWorkItemsRequest();
        missing.setSourceType("DOCUMENT");
        missing.setSourceId("d-404");
        assertBiz(() -> service.extract(missing), "A0420");
    }

    @Test
    void extractConversationMessageRequiresOwnership() {
        ConversationMessage mine = new ConversationMessage();
        mine.setId(501L);
        mine.setUserId(USER_ID);
        when(conversationMessageMapper.selectById(501L, TENANT_ID)).thenReturn(mine);
        ExtractWorkItemsRequest ok = new ExtractWorkItemsRequest();
        ok.setSourceType("CONVERSATION_MESSAGE");
        ok.setSourceId("501");
        assertThat(service.extract(ok).getTaskId()).isEqualTo("task-1");

        ConversationMessage others = new ConversationMessage();
        others.setId(502L);
        others.setUserId(OTHER_ID);
        when(conversationMessageMapper.selectById(502L, TENANT_ID)).thenReturn(others);
        ExtractWorkItemsRequest forbidden = new ExtractWorkItemsRequest();
        forbidden.setSourceType("CONVERSATION_MESSAGE");
        forbidden.setSourceId("502");
        assertBiz(() -> service.extract(forbidden), "A0302");

        ExtractWorkItemsRequest missing = new ExtractWorkItemsRequest();
        missing.setSourceType("CONVERSATION_MESSAGE");
        missing.setSourceId("503");
        assertBiz(() -> service.extract(missing), "A0420");

        ExtractWorkItemsRequest badId = new ExtractWorkItemsRequest();
        badId.setSourceType("CONVERSATION_MESSAGE");
        badId.setSourceId("abc");
        assertBiz(() -> service.extract(badId), "A0402");
    }

    @Test
    void extractFailsWhenTaskServiceReturnsEmptyId() {
        when(taskPort.createTask(any())).thenReturn(new TaskPort.TaskCreated("", "CREATED"));
        ExtractWorkItemsRequest request = new ExtractWorkItemsRequest();
        request.setSourceType("TEXT");
        request.setText("内容");
        assertBiz(() -> service.extract(request), "B0001");
        verify(auditPort, never()).record(any());
    }

    // =====================================================================
    // 12.5 待办详情
    // =====================================================================

    @Test
    void detailReturnsCommentCountForOwner() {
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(item(ITEM_ID, "TODO"));
        when(commentMapper.countByWorkItem(TENANT_ID, ITEM_ID)).thenReturn(3L);

        WorkItemVO vo = service.detail(ITEM);

        assertThat(vo.getWorkItemId()).isEqualTo(ITEM);
        assertThat(vo.getCommentCount()).isEqualTo(3);
        assertThat(vo.getDescription()).isEqualTo("本周进展");
        assertThat(vo.getSyncStatus()).isEqualTo("NOT_SYNCED");
    }

    @Test
    void detailAllowsAdminAndSameDeptManager() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setCreatorId(OUTSIDER_ID);
        stored.setOwnerId(OTHER_ID);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);
        when(commentMapper.countByWorkItem(TENANT_ID, ITEM_ID)).thenReturn(0L);

        loginAs(ADMIN, DEPT_A, "PLATFORM_ADMIN");
        assertThat(service.detail(ITEM).getWorkItemId()).isEqualTo(ITEM);

        loginAs(MGR, DEPT_B, "DEPT_MANAGER");
        assertThat(service.detail(ITEM).getWorkItemId()).isEqualTo(ITEM);

        loginAs(MGR, "9003", "DEPT_MANAGER");
        assertThat(service.detail(ITEM).getWorkItemId()).isEqualTo(ITEM);

        loginAs(MGR, DEPT_A, "DEPT_MANAGER");
        assertBiz(() -> service.detail(ITEM), "A0302");
    }

    @Test
    void detailRejectsUnrelatedUserAndMissingItem() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setCreatorId(OUTSIDER_ID);
        stored.setOwnerId(OUTSIDER_ID);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);
        assertBiz(() -> service.detail(ITEM), "A0302");

        when(workItemMapper.selectByIdAndTenant(ITEM2_ID, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.detail(ITEM2), "A0420");

        assertBiz(() -> service.detail("abc"), "A0402");
    }

    // =====================================================================
    // 12.6 修改待办
    // =====================================================================

    @Test
    void updateAppliesFieldsWithPresenceAndMarksPendingSync() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setVersion(2);
        stored.setExternalTaskId("ext-1");
        stored.setSyncStatus("SYNCED");
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);
        UpdateWorkItemRequest request = new UpdateWorkItemRequest();
        request.setVersion(2);
        request.setTitle("  新标题  ");
        request.setDescription("新描述");
        request.setOwnerId(OTHER);
        request.setDueTime(LocalDateTime.of(2026, 12, 31, 9, 30));
        request.setPriority("urgent");

        WorkItemVO vo = service.update(ITEM, request);

        ArgumentCaptor<WorkItem> captor = ArgumentCaptor.forClass(WorkItem.class);
        verify(workItemMapper).updateWithVersion(captor.capture(), eq(2));
        WorkItem updated = captor.getValue();
        assertThat(updated.getTitle()).isEqualTo("新标题");
        assertThat(updated.getDescription()).isEqualTo("新描述");
        assertThat(updated.getOwnerId()).isEqualTo(OTHER_ID);
        assertThat(updated.getOwnerName()).isEqualTo("李四");
        assertThat(updated.getDueTime()).isEqualTo(OffsetDateTime.of(2026, 12, 31, 9, 30, 0, 0, ZoneOffset.UTC));
        assertThat(updated.getPriority()).isEqualTo("URGENT");
        assertThat(updated.getSyncStatus()).isEqualTo("PENDING_SYNC");
        assertThat(updated.getVersion()).isEqualTo(3);
        assertThat(updated.getUpdatedAt()).isEqualTo(NOW);
        assertThat(vo.getTitle()).isEqualTo("新标题");
        assertThat(vo.getOwnerName()).isEqualTo("李四");
        assertThat(vo.getDueTime()).isEqualTo("2026-12-31 09:30:00");
        assertThat(vo.getSyncStatus()).isEqualTo("PENDING_SYNC");
        assertThat(vo.getVersion()).isEqualTo(3);
        verify(auditPort).record(new AuditPort.AuditEvent(TENANT, USER, "work_item.update",
                "WORK_ITEM", ITEM, "SUCCESS", "version=3"));
    }

    @Test
    void updateOnlyTouchesFieldsPresentInRequest() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setVersion(1);
        stored.setDescription("旧描述");
        stored.setDueTime(OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC));
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);
        UpdateWorkItemRequest request = new UpdateWorkItemRequest();
        request.setVersion(1);
        request.setTitle("只改标题");

        WorkItemVO vo = service.update(ITEM, request);

        ArgumentCaptor<WorkItem> captor = ArgumentCaptor.forClass(WorkItem.class);
        verify(workItemMapper).updateWithVersion(captor.capture(), eq(1));
        WorkItem updated = captor.getValue();
        assertThat(updated.getTitle()).isEqualTo("只改标题");
        assertThat(updated.getDescription()).isEqualTo("旧描述");
        assertThat(updated.getOwnerId()).isEqualTo(USER_ID);
        assertThat(updated.getDueTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC));
        assertThat(updated.getPriority()).isEqualTo("MEDIUM");
        assertThat(updated.getSyncStatus()).isEqualTo("NOT_SYNCED");
        assertThat(vo.getDueTime()).isEqualTo("2026-12-30 06:00:00");
        assertThat(vo.getSyncStatus()).isEqualTo("NOT_SYNCED");
    }

    @Test
    void updateAllowsClearingDueTimeAndOwner() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setVersion(1);
        stored.setOwnerId(OTHER_ID);
        stored.setOwnerName("李四");
        stored.setDueTime(OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC));
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);
        UpdateWorkItemRequest request = new UpdateWorkItemRequest();
        request.setVersion(1);
        request.setDueTime(null);
        request.setOwnerId("");
        request.setDescription(null);

        WorkItemVO vo = service.update(ITEM, request);

        assertThat(vo.getDueTime()).isEmpty();
        assertThat(vo.getOwnerId()).isEmpty();
        assertThat(vo.getOwnerName()).isEmpty();
        assertThat(vo.getDescription()).isEmpty();
        ArgumentCaptor<WorkItem> captor = ArgumentCaptor.forClass(WorkItem.class);
        verify(workItemMapper).updateWithVersion(captor.capture(), eq(1));
        assertThat(captor.getValue().getOwnerId()).isNull();
        assertThat(captor.getValue().getDueTime()).isNull();
    }

    @Test
    void updateValidatesVersionAndPresenceFields() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setVersion(2);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);

        UpdateWorkItemRequest missingVersion = new UpdateWorkItemRequest();
        missingVersion.setTitle("x");
        assertBiz(() -> service.update(ITEM, missingVersion), "A0401");

        UpdateWorkItemRequest stale = new UpdateWorkItemRequest();
        stale.setVersion(1);
        stale.setTitle("x");
        assertBiz(() -> service.update(ITEM, stale), "A0430");

        UpdateWorkItemRequest blankTitle = new UpdateWorkItemRequest();
        blankTitle.setVersion(2);
        blankTitle.setTitle("   ");
        assertBiz(() -> service.update(ITEM, blankTitle), "A0401");

        UpdateWorkItemRequest longTitle = new UpdateWorkItemRequest();
        longTitle.setVersion(2);
        longTitle.setTitle("a".repeat(121));
        assertBiz(() -> service.update(ITEM, longTitle), "A0403");

        UpdateWorkItemRequest longDesc = new UpdateWorkItemRequest();
        longDesc.setVersion(2);
        longDesc.setDescription("b".repeat(2001));
        assertBiz(() -> service.update(ITEM, longDesc), "A0403");

        UpdateWorkItemRequest badPriority = new UpdateWorkItemRequest();
        badPriority.setVersion(2);
        badPriority.setPriority("CRITICAL");
        assertBiz(() -> service.update(ITEM, badPriority), "A0402");

        UpdateWorkItemRequest unknownOwner = new UpdateWorkItemRequest();
        unknownOwner.setVersion(2);
        unknownOwner.setOwnerId("999999");
        assertBiz(() -> service.update(ITEM, unknownOwner), "A0402");

        UpdateWorkItemRequest disabledOwner = new UpdateWorkItemRequest();
        disabledOwner.setVersion(2);
        disabledOwner.setOwnerId(DISABLED);
        assertBiz(() -> service.update(ITEM, disabledOwner), "A0402");

        assertBiz(() -> service.update(ITEM, null), "A0401");
        verify(workItemMapper, never()).updateWithVersion(any(), anyInt());
    }

    @Test
    void updateRejectsStaleWriteAndUnauthorizedUser() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setVersion(1);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);
        when(workItemMapper.updateWithVersion(any(), anyInt())).thenReturn(0);
        UpdateWorkItemRequest request = new UpdateWorkItemRequest();
        request.setVersion(1);
        request.setTitle("x");
        assertBiz(() -> service.update(ITEM, request), "A0430");

        WorkItem foreign = item(ITEM_ID, "TODO");
        foreign.setCreatorId(OUTSIDER_ID);
        foreign.setOwnerId(OUTSIDER_ID);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(foreign);
        assertBiz(() -> service.update(ITEM, request), "A0302");

        when(workItemMapper.selectByIdAndTenant(ITEM2_ID, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.update(ITEM2, request), "A0420");
    }

    // =====================================================================
    // 12.7 变更待办状态
    // =====================================================================

    @Test
    void updateStatusMovesTodoToDoingAndAddsComment() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setVersion(1);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);
        UpdateWorkItemStatusRequest request = new UpdateWorkItemStatusRequest();
        request.setStatus("doing");
        request.setVersion(1);
        request.setComment("  开始处理  ");

        WorkItemVO vo = service.updateStatus(ITEM, request);

        assertThat(vo.getStatus()).isEqualTo("DOING");
        assertThat(vo.getCompletedAt()).isEmpty();
        assertThat(vo.getVersion()).isEqualTo(2);
        assertThat(vo.getUpdatedAt()).isEqualTo("2026-12-25 06:00:00");
        ArgumentCaptor<WorkItemComment> captor = ArgumentCaptor.forClass(WorkItemComment.class);
        verify(commentMapper).insertComment(captor.capture());
        WorkItemComment comment = captor.getValue();
        assertThat(comment.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(comment.getWorkItemId()).isEqualTo(ITEM_ID);
        assertThat(comment.getAuthorId()).isEqualTo(USER_ID);
        assertThat(comment.getAuthorName()).isEqualTo("张三");
        assertThat(comment.getContent()).isEqualTo("开始处理");
        assertThat(comment.getCreatedAt()).isEqualTo(NOW);
        assertThat(comment.getDeletedAt()).isNull();
        verify(workItemMapper).updateWithVersion(stored, 1);
        verify(auditPort).record(new AuditPort.AuditEvent(TENANT, USER, "work_item.status.update",
                "WORK_ITEM", ITEM, "SUCCESS", "status=TODO->DOING,version=2"));
    }

    @Test
    void updateStatusToDoneSetsCompletedAtAndReopenClearsIt() {
        WorkItem stored = item(ITEM_ID, "DOING");
        stored.setVersion(0);
        stored.setExternalTaskId("ext-1");
        stored.setSyncStatus("SYNCED");
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);
        UpdateWorkItemStatusRequest done = new UpdateWorkItemStatusRequest();
        done.setStatus("DONE");
        done.setVersion(0);
        done.setComment("   ");

        WorkItemVO doneVo = service.updateStatus(ITEM, done);

        assertThat(doneVo.getStatus()).isEqualTo("DONE");
        assertThat(doneVo.getCompletedAt()).isEqualTo("2026-12-25 06:00:00");
        assertThat(doneVo.getSyncStatus()).isEqualTo("PENDING_SYNC");
        assertThat(doneVo.getVersion()).isEqualTo(1);
        verify(commentMapper, never()).insertComment(any());

        WorkItem reopened = item(ITEM2_ID, "DONE");
        reopened.setVersion(3);
        reopened.setCompletedAt(NOW.minusDays(1));
        when(workItemMapper.selectByIdAndTenant(ITEM2_ID, TENANT_ID)).thenReturn(reopened);
        UpdateWorkItemStatusRequest todo = new UpdateWorkItemStatusRequest();
        todo.setStatus("TODO");
        todo.setVersion(3);

        WorkItemVO reopenedVo = service.updateStatus(ITEM2, todo);

        assertThat(reopenedVo.getStatus()).isEqualTo("TODO");
        assertThat(reopenedVo.getCompletedAt()).isEmpty();
        assertThat(reopenedVo.getVersion()).isEqualTo(4);
    }

    @Test
    void updateStatusEnforcesTransitionTable() {
        WorkItem done = item(ITEM_ID, "DONE");
        done.setVersion(1);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(done);
        UpdateWorkItemStatusRequest toDoing = new UpdateWorkItemStatusRequest();
        toDoing.setStatus("DOING");
        toDoing.setVersion(1);
        assertThatThrownBy(() -> service.updateStatus(ITEM, toDoing))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("A0430");
                    assertThat(e.getMessage()).contains("DONE -> DOING");
                });

        WorkItem cancelled = item(ITEM2_ID, "CANCELLED");
        cancelled.setVersion(1);
        when(workItemMapper.selectByIdAndTenant(ITEM2_ID, TENANT_ID)).thenReturn(cancelled);
        UpdateWorkItemStatusRequest toDone = new UpdateWorkItemStatusRequest();
        toDone.setStatus("DONE");
        toDone.setVersion(1);
        assertBiz(() -> service.updateStatus(ITEM2, toDone), "A0430");

        UpdateWorkItemStatusRequest toTodo = new UpdateWorkItemStatusRequest();
        toTodo.setStatus("TODO");
        toTodo.setVersion(1);
        when(workItemMapper.updateWithVersion(any(), anyInt())).thenReturn(1);
        assertThat(service.updateStatus(ITEM2, toTodo).getStatus()).isEqualTo("TODO");
    }

    @Test
    void updateStatusValidatesRequestAndPermissions() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setVersion(1);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);

        UpdateWorkItemStatusRequest invalidStatus = new UpdateWorkItemStatusRequest();
        invalidStatus.setStatus("ARCHIVED");
        invalidStatus.setVersion(1);
        assertBiz(() -> service.updateStatus(ITEM, invalidStatus), "A0402");

        UpdateWorkItemStatusRequest missingVersion = new UpdateWorkItemStatusRequest();
        missingVersion.setStatus("DOING");
        assertBiz(() -> service.updateStatus(ITEM, missingVersion), "A0401");

        UpdateWorkItemStatusRequest stale = new UpdateWorkItemStatusRequest();
        stale.setStatus("DOING");
        stale.setVersion(9);
        assertBiz(() -> service.updateStatus(ITEM, stale), "A0430");

        UpdateWorkItemStatusRequest longComment = new UpdateWorkItemStatusRequest();
        longComment.setStatus("DOING");
        longComment.setVersion(1);
        longComment.setComment("c".repeat(501));
        assertBiz(() -> service.updateStatus(ITEM, longComment), "A0403");

        assertBiz(() -> service.updateStatus(ITEM, null), "A0401");

        when(workItemMapper.updateWithVersion(any(), anyInt())).thenReturn(0);
        UpdateWorkItemStatusRequest conflict = new UpdateWorkItemStatusRequest();
        conflict.setStatus("DOING");
        conflict.setVersion(1);
        assertBiz(() -> service.updateStatus(ITEM, conflict), "A0430");

        WorkItem foreign = item(ITEM_ID, "TODO");
        foreign.setCreatorId(OUTSIDER_ID);
        foreign.setOwnerId(OUTSIDER_ID);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(foreign);
        when(workItemMapper.updateWithVersion(any(), anyInt())).thenReturn(1);
        assertBiz(() -> service.updateStatus(ITEM, conflict), "A0302");

        when(workItemMapper.selectByIdAndTenant(ITEM2_ID, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.updateStatus(ITEM2, conflict), "A0420");
        verify(commentMapper, never()).insertComment(any());
    }

    // =====================================================================
    // 12.8 删除待办
    // =====================================================================

    @Test
    void deleteByCreatorSoftDeletesAndKeepsExternalTaskFlag() {
        WorkItem stored = item(ITEM_ID, "TODO");
        stored.setExternalTaskId("ext-9");
        when(workItemMapper.selectAnyByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(stored);

        WorkItemDeleteVO vo = service.delete(ITEM);

        assertThat(vo.getWorkItemId()).isEqualTo(ITEM);
        assertThat(vo.getDeleted()).isTrue();
        assertThat(vo.getExternalTaskRemained()).isTrue();
        verify(workItemMapper).softDelete(ITEM_ID, TENANT_ID, NOW);
        verify(auditPort).record(new AuditPort.AuditEvent(TENANT, USER, "work_item.delete",
                "WORK_ITEM", ITEM, "SUCCESS", "externalTaskRemained=true"));
    }

    @Test
    void deleteWithoutExternalTaskReportsFalse() {
        when(workItemMapper.selectAnyByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(item(ITEM_ID, "TODO"));

        WorkItemDeleteVO vo = service.delete(ITEM);

        assertThat(vo.getDeleted()).isTrue();
        assertThat(vo.getExternalTaskRemained()).isFalse();
        verify(workItemMapper).softDelete(ITEM_ID, TENANT_ID, NOW);
    }

    @Test
    void deleteIsIdempotentForAlreadyDeletedItem() {
        WorkItem deleted = item(ITEM_ID, "TODO");
        deleted.setDeletedAt(NOW.minusDays(1));
        when(workItemMapper.selectAnyByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(deleted);

        WorkItemDeleteVO vo = service.delete(ITEM);

        assertThat(vo.getDeleted()).isTrue();
        verify(workItemMapper, never()).softDelete(anyLong(), anyLong(), any());
        verify(auditPort, never()).record(any());
    }

    @Test
    void deleteRequiresCreatorOrAdmin() {
        WorkItem othersItem = item(ITEM_ID, "TODO");
        othersItem.setOwnerId(USER_ID);
        othersItem.setOwnerName("张三");
        othersItem.setCreatorId(OUTSIDER_ID);
        othersItem.setCreatorName("王五");
        when(workItemMapper.selectAnyByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(othersItem);

        assertBiz(() -> service.delete(ITEM), "A0302");
        verify(workItemMapper, never()).softDelete(anyLong(), anyLong(), any());

        loginAs(ADMIN, DEPT_A, "PLATFORM_ADMIN");
        WorkItemDeleteVO vo = service.delete(ITEM);
        assertThat(vo.getDeleted()).isTrue();
        verify(workItemMapper).softDelete(ITEM_ID, TENANT_ID, NOW);
    }

    @Test
    void deleteRejectsMissingOrInvalidId() {
        when(workItemMapper.selectAnyByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.delete(ITEM), "A0420");
        assertBiz(() -> service.delete("abc"), "A0402");
    }

    // =====================================================================
    // 12.9 评论列表
    // =====================================================================

    @Test
    void commentsMapsPageWithAscOrder() {
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(item(ITEM_ID, "TODO"));
        when(commentMapper.countByWorkItem(TENANT_ID, ITEM_ID)).thenReturn(2L);
        WorkItemComment c1 = comment(501L, "第一条", NOW.minusHours(1));
        WorkItemComment c2 = comment(502L, "第二条", NOW);
        when(commentMapper.selectPage(TENANT_ID, ITEM_ID, true, 10, 0L)).thenReturn(List.of(c1, c2));
        PageQuery query = new PageQuery();
        query.setPageSize(10);
        query.setSortBy("createdAt");
        query.setSortOrder("ASC");

        PageResult<WorkItemCommentVO> result = service.comments(ITEM, query);

        assertThat(result.getTotal()).isEqualTo(2L);
        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(10);
        assertThat(result.getList()).extracting(WorkItemCommentVO::getCommentId).containsExactly("501", "502");
        WorkItemCommentVO first = result.getList().get(0);
        assertThat(first.getContent()).isEqualTo("第一条");
        assertThat(first.getAuthorId()).isEqualTo(USER);
        assertThat(first.getAuthorName()).isEqualTo("张三");
        assertThat(first.getAvatarUrl()).isEmpty();
        assertThat(first.getCreatedAt()).isEqualTo("2026-12-25 05:00:00");
    }

    @Test
    void commentsReturnsEmptyWhenNoCommentsAndClampsPage() {
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(item(ITEM_ID, "TODO"));
        when(commentMapper.countByWorkItem(TENANT_ID, ITEM_ID)).thenReturn(0L);
        PageResult<WorkItemCommentVO> empty = service.comments(ITEM, null);
        assertThat(empty.getTotal()).isZero();
        assertThat(empty.getList()).isEmpty();
        verify(commentMapper, never()).selectPage(anyLong(), anyLong(), any(Boolean.class), anyInt(), anyLong());

        when(commentMapper.countByWorkItem(TENANT_ID, ITEM_ID)).thenReturn(25L);
        when(commentMapper.selectPage(anyLong(), anyLong(), any(Boolean.class), anyInt(), anyLong()))
                .thenReturn(List.of(comment(501L, "x", NOW)));
        PageQuery query = new PageQuery();
        query.setPageNum(9);
        query.setPageSize(10);
        PageResult<WorkItemCommentVO> clamped = service.comments(ITEM, query);
        assertThat(clamped.getPageNum()).isEqualTo(3);
        verify(commentMapper).selectPage(TENANT_ID, ITEM_ID, false, 10, 20L);
    }

    @Test
    void commentsValidatesSortAndAccess() {
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(item(ITEM_ID, "TODO"));

        PageQuery badSort = new PageQuery();
        badSort.setSortBy("content");
        assertBiz(() -> service.comments(ITEM, badSort), "A0402");

        PageQuery tooLarge = new PageQuery();
        tooLarge.setPageSize(101);
        assertBiz(() -> service.comments(ITEM, tooLarge), "A0403");

        WorkItem foreign = item(ITEM_ID, "TODO");
        foreign.setCreatorId(OUTSIDER_ID);
        foreign.setOwnerId(OUTSIDER_ID);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(foreign);
        assertBiz(() -> service.comments(ITEM, null), "A0302");

        when(workItemMapper.selectByIdAndTenant(ITEM2_ID, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.comments(ITEM2, null), "A0420");
        verify(commentMapper, never()).selectPage(anyLong(), anyLong(), any(Boolean.class), anyInt(), anyLong());
    }

    // =====================================================================
    // 12.10 添加评论
    // =====================================================================

    @Test
    void addCommentTrimsContentAndReturnsCreated() {
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(item(ITEM_ID, "TODO"));
        AddCommentRequest request = new AddCommentRequest();
        request.setContent("  需要协助  ");

        WorkItemCommentCreatedVO vo = service.addComment(ITEM, request);

        ArgumentCaptor<WorkItemComment> captor = ArgumentCaptor.forClass(WorkItemComment.class);
        verify(commentMapper).insertComment(captor.capture());
        WorkItemComment saved = captor.getValue();
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(saved.getWorkItemId()).isEqualTo(ITEM_ID);
        assertThat(saved.getAuthorId()).isEqualTo(USER_ID);
        assertThat(saved.getAuthorName()).isEqualTo("张三");
        assertThat(saved.getContent()).isEqualTo("需要协助");
        assertThat(saved.getCreatedAt()).isEqualTo(NOW);
        assertThat(saved.getDeletedAt()).isNull();

        assertThat(vo.getCommentId()).isEqualTo(String.valueOf(saved.getId()));
        assertThat(vo.getWorkItemId()).isEqualTo(ITEM);
        assertThat(vo.getContent()).isEqualTo("需要协助");
        assertThat(vo.getAuthorId()).isEqualTo(USER);
        assertThat(vo.getAuthorName()).isEqualTo("张三");
        assertThat(vo.getCreatedAt()).isEqualTo("2026-12-25 06:00:00");
        verify(auditPort).record(new AuditPort.AuditEvent(TENANT, USER, "work_item.comment.add",
                "WORK_ITEM", ITEM, "SUCCESS", "commentId=" + saved.getId()));
    }

    @Test
    void addCommentValidatesContentAndAccess() {
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(item(ITEM_ID, "TODO"));

        AddCommentRequest blank = new AddCommentRequest();
        blank.setContent("   ");
        assertBiz(() -> service.addComment(ITEM, blank), "A0401");

        AddCommentRequest tooLong = new AddCommentRequest();
        tooLong.setContent("c".repeat(1001));
        assertBiz(() -> service.addComment(ITEM, tooLong), "A0403");

        assertBiz(() -> service.addComment(ITEM, null), "A0401");

        WorkItem foreign = item(ITEM_ID, "TODO");
        foreign.setCreatorId(OUTSIDER_ID);
        foreign.setOwnerId(OUTSIDER_ID);
        when(workItemMapper.selectByIdAndTenant(ITEM_ID, TENANT_ID)).thenReturn(foreign);
        AddCommentRequest ok = new AddCommentRequest();
        ok.setContent("x");
        assertBiz(() -> service.addComment(ITEM, ok), "A0302");

        when(workItemMapper.selectByIdAndTenant(ITEM2_ID, TENANT_ID)).thenReturn(null);
        assertBiz(() -> service.addComment(ITEM2, ok), "A0420");
        verify(commentMapper, never()).insertComment(any());
    }

    // =====================================================================
    // 12.11 提交待办同步
    // =====================================================================

    @Test
    @SuppressWarnings("unchecked")
    void syncCreatesWorkItemSyncConfirmationWithDedupedItems() {
        WorkItem create = item(1001L, "TODO");
        create.setSyncStatus("NOT_SYNCED");
        create.setExternalTaskId("");
        create.setDueTime(OffsetDateTime.of(2026, 12, 31, 8, 0, 0, 0, ZoneOffset.UTC));
        WorkItem update = item(1002L, "DOING");
        update.setSyncStatus("SYNCED");
        update.setExternalTaskId("ext-2");
        update.setOwnerId(OTHER_ID);
        update.setOwnerName("李四");
        when(workItemMapper.selectByIdAndTenant(1001L, TENANT_ID)).thenReturn(create);
        when(workItemMapper.selectByIdAndTenant(1002L, TENANT_ID)).thenReturn(update);
        WorkItemSyncRequest request = new WorkItemSyncRequest();
        request.setWorkItemIds(new ArrayList<>(List.of("1001", "1002", "1001")));
        request.setTarget("FEISHU_TASK");

        ConfirmationRefVO vo = service.sync(request);

        assertThat(vo.getConfirmationId()).isEqualTo("conf-1");
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getExpiresAt()).isEqualTo("2026-12-26 06:00:00");

        ArgumentCaptor<ConfirmationPort.CreateConfirmationCommand> captor =
                ArgumentCaptor.forClass(ConfirmationPort.CreateConfirmationCommand.class);
        verify(confirmationPort).create(captor.capture());
        ConfirmationPort.CreateConfirmationCommand cmd = captor.getValue();
        assertThat(cmd.tenantId()).isEqualTo(TENANT);
        assertThat(cmd.requestedBy()).isEqualTo(USER);
        assertThat(cmd.confirmationType()).isEqualTo(ConfirmationConfirmationType.WORK_ITEM_SYNC);
        assertThat(cmd.riskLevel()).isEqualTo(ConfirmationRiskLevel.MEDIUM);
        assertThat(cmd.title()).isEqualTo("同步待办到飞书任务（2 项）");
        assertThat(cmd.summary()).isEqualTo("将同步 2 个待办到飞书任务（新建 1，更新 1）");
        assertThat(cmd.editableFields()).isEmpty();
        assertThat(cmd.expiresAt()).isEqualTo(NOW.plusHours(24));
        assertThat(cmd.taskId()).isNull();
        assertThat(cmd.stepId()).isNull();
        assertThat(cmd.payload()).containsEntry("target", "FEISHU_TASK")
                .containsEntry("workItemIds", List.of("1001", "1002"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) cmd.payload().get("items");
        assertThat(items).hasSize(2);
        Map<String, Object> first = items.get(0);
        assertThat(first).containsEntry("workItemId", "1001")
                .containsEntry("title", "写周报")
                .containsEntry("ownerId", USER)
                .containsEntry("ownerName", "张三")
                .containsEntry("dueTime", "2026-12-31 08:00:00")
                .containsEntry("priority", "MEDIUM")
                .containsEntry("action", "CREATE")
                .containsEntry("externalTaskId", "")
                .containsEntry("syncStatus", "NOT_SYNCED")
                .containsEntry("version", 1);
        Map<String, Object> second = items.get(1);
        assertThat(second).containsEntry("workItemId", "1002")
                .containsEntry("ownerId", OTHER)
                .containsEntry("ownerName", "李四")
                .containsEntry("action", "UPDATE")
                .containsEntry("externalTaskId", "ext-2")
                .containsEntry("syncStatus", "SYNCED");
        verify(workItemMapper, never()).insertWorkItem(any());
        verify(workItemMapper, never()).updateWithVersion(any(), anyInt());
        verify(auditPort).record(new AuditPort.AuditEvent(TENANT, USER, "work_item.sync.submit",
                "WORK_ITEM", "1001,1002", "SUCCESS", "confirmationId=conf-1,create=1,update=1"));
    }

    @Test
    void syncFallsBackToDefaultStatusAndExpiry() {
        when(workItemMapper.selectByIdAndTenant(1001L, TENANT_ID)).thenReturn(item(1001L, "TODO"));
        when(confirmationPort.create(any())).thenReturn(
                new ConfirmationPort.CreatedConfirmation("conf-2", null, null));
        WorkItemSyncRequest request = new WorkItemSyncRequest();
        request.setWorkItemIds(new ArrayList<>(List.of("1001")));
        request.setTarget("FEISHU_TASK");

        ConfirmationRefVO vo = service.sync(request);

        assertThat(vo.getConfirmationId()).isEqualTo("conf-2");
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getExpiresAt()).isEqualTo("2026-12-26 06:00:00");
    }

    @Test
    void syncValidatesIdsTargetAndPermissions() {
        WorkItemSyncRequest empty = new WorkItemSyncRequest();
        empty.setWorkItemIds(new ArrayList<>());
        empty.setTarget("FEISHU_TASK");
        assertBiz(() -> service.sync(empty), "A0401");

        List<String> fiftyOne = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            fiftyOne.add(String.valueOf(1000 + i));
        }
        WorkItemSyncRequest tooMany = new WorkItemSyncRequest();
        tooMany.setWorkItemIds(fiftyOne);
        tooMany.setTarget("FEISHU_TASK");
        assertBiz(() -> service.sync(tooMany), "A0403");

        WorkItemSyncRequest badTarget = new WorkItemSyncRequest();
        badTarget.setWorkItemIds(new ArrayList<>(List.of("1001")));
        badTarget.setTarget("OTHER");
        assertBiz(() -> service.sync(badTarget), "A0402");

        WorkItemSyncRequest blankId = new WorkItemSyncRequest();
        blankId.setWorkItemIds(new ArrayList<>(List.of("1001", " ")));
        blankId.setTarget("FEISHU_TASK");
        assertBiz(() -> service.sync(blankId), "A0402");

        WorkItemSyncRequest badId = new WorkItemSyncRequest();
        badId.setWorkItemIds(new ArrayList<>(List.of("abc")));
        badId.setTarget("FEISHU_TASK");
        assertBiz(() -> service.sync(badId), "A0402");

        assertBiz(() -> service.sync(null), "A0401");

        when(workItemMapper.selectByIdAndTenant(1001L, TENANT_ID)).thenReturn(null);
        WorkItemSyncRequest missing = new WorkItemSyncRequest();
        missing.setWorkItemIds(new ArrayList<>(List.of("1001")));
        missing.setTarget("FEISHU_TASK");
        assertBiz(() -> service.sync(missing), "A0420");

        WorkItem foreign = item(1001L, "TODO");
        foreign.setCreatorId(OUTSIDER_ID);
        foreign.setOwnerId(OUTSIDER_ID);
        when(workItemMapper.selectByIdAndTenant(1001L, TENANT_ID)).thenReturn(foreign);
        assertBiz(() -> service.sync(missing), "A0302");

        WorkItem mine = item(1001L, "TODO");
        when(workItemMapper.selectByIdAndTenant(1001L, TENANT_ID)).thenReturn(mine);
        when(confirmationPort.create(any())).thenReturn(
                new ConfirmationPort.CreatedConfirmation("", "PENDING", NOW.plusHours(24)));
        assertBiz(() -> service.sync(missing), "B0001");
        verify(auditPort, never()).record(any());
    }

    // =====================================================================
    // 测试数据与断言辅助
    // =====================================================================

    private static void assertBiz(ThrowableAssert.ThrowingCallable call, String errorCode) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(errorCode));
    }

    private void loginAs(String userId, String deptId, String... roles) {
        AuthContext.set(new UserPrincipal(userId, TENANT, deptId, nameFor(userId), userId + "@example.com",
                Set.of(roles), Set.of(), 1));
    }

    private static String nameFor(String userId) {
        if (USER.equals(userId)) {
            return "张三";
        }
        if (MGR.equals(userId)) {
            return "主管";
        }
        if (ADMIN.equals(userId)) {
            return "管理员";
        }
        if (OTHER.equals(userId)) {
            return "李四";
        }
        if (OUTSIDER.equals(userId)) {
            return "王五";
        }
        return "用户" + userId;
    }

    private void stubUsers() {
        when(userDirectoryPort.findById(TENANT, USER)).thenReturn(Optional.of(
                new UserDirectoryPort.UserInfo(USER, TENANT, "张三", "zhangsan@example.com", DEPT_A, "ACTIVE")));
        when(userDirectoryPort.findById(TENANT, MGR)).thenReturn(Optional.of(
                new UserDirectoryPort.UserInfo(MGR, TENANT, "主管", "mgr@example.com", DEPT_A, "ACTIVE")));
        when(userDirectoryPort.findById(TENANT, ADMIN)).thenReturn(Optional.of(
                new UserDirectoryPort.UserInfo(ADMIN, TENANT, "管理员", "admin@example.com", DEPT_A, "ACTIVE")));
        when(userDirectoryPort.findById(TENANT, OTHER)).thenReturn(Optional.of(
                new UserDirectoryPort.UserInfo(OTHER, TENANT, "李四", "lisi@example.com", DEPT_B, "ACTIVE")));
        when(userDirectoryPort.findById(TENANT, OUTSIDER)).thenReturn(Optional.of(
                new UserDirectoryPort.UserInfo(OUTSIDER, TENANT, "王五", "wangwu@example.com", "9003", "ACTIVE")));
        when(userDirectoryPort.findById(TENANT, DISABLED)).thenReturn(Optional.of(
                new UserDirectoryPort.UserInfo(DISABLED, TENANT, "离职", "left@example.com", DEPT_A, "DISABLED")));
    }

    private static WorkItem item(long id, String status) {
        WorkItem w = new WorkItem();
        w.setId(id);
        w.setTenantId(TENANT_ID);
        w.setTitle("写周报");
        w.setDescription("本周进展");
        w.setStatus(status);
        w.setPriority("MEDIUM");
        w.setOwnerId(USER_ID);
        w.setOwnerName("张三");
        w.setCreatorId(USER_ID);
        w.setCreatorName("张三");
        w.setSourceType("MANUAL");
        w.setExternalTaskId("");
        w.setSyncStatus("NOT_SYNCED");
        w.setVersion(1);
        w.setCreatedAt(NOW.minusDays(1));
        w.setUpdatedAt(NOW.minusDays(1));
        return w;
    }

    private static WorkItemComment comment(long id, String content, OffsetDateTime createdAt) {
        WorkItemComment c = new WorkItemComment();
        c.setId(id);
        c.setTenantId(TENANT_ID);
        c.setWorkItemId(ITEM_ID);
        c.setAuthorId(USER_ID);
        c.setAuthorName("张三");
        c.setContent(content);
        c.setCreatedAt(createdAt);
        return c;
    }
}
