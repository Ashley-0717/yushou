package com.yushou.api.workbench.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.workbench.dto.NotificationView;
import com.yushou.api.workbench.dto.ReadFlagsRequest;
import com.yushou.api.workbench.dto.ReadFlagsResponse;
import com.yushou.api.workbench.service.impl.MessageServiceImpl;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.Notification;
import com.yushou.mapper.NotificationMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessageServiceImplTest {

    private static final String TENANT = "100";
    private static final String USER = "200";

    private NotificationMapper notificationMapper;
    private ObjectMapper objectMapper;
    private MessageServiceImpl service;

    @BeforeAll
    static void initMybatisPlusTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                Notification.class);
    }

    @BeforeEach
    void setUp() {
        notificationMapper = mock(NotificationMapper.class);
        objectMapper = new ObjectMapper();
        service = new MessageServiceImpl(notificationMapper, objectMapper);
        AuthContext.set(new UserPrincipal(USER, TENANT, "300", "林晓彤", "a@example.com",
                Set.of("EMPLOYEE"), Set.of(), 0));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private Notification notification(long id, String channels) {
        Notification n = new Notification();
        n.setId(id);
        n.setTenantId(100L);
        n.setUserId(200L);
        n.setMessageType("TASK_PROGRESS");
        n.setTitle("任务进度");
        n.setContent("内容");
        n.setBizType("TASK");
        n.setBizId(9001L);
        n.setReadStatus("UNREAD");
        n.setChannels(channels);
        n.setCreatedAt(OffsetDateTime.of(2026, 12, 25, 10, 0, 0, 0, ZoneOffset.UTC));
        n.setReadAt(null);
        return n;
    }

    private BizException biz(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String code) {
        BizException ex = org.assertj.core.api.Assertions.catchThrowableOfType(callable, BizException.class);
        assertThat(ex).isNotNull();
        assertThat(ex.getErrorCode()).isEqualTo(code);
        return ex;
    }

    // ------------------------------------------------------------------ list

    @Test
    void listUnauthenticatedWhenNoPrincipal() {
        AuthContext.clear();

        BizException ex = biz(() -> service.list(null, null, null, null, null, null), "A0201");

        assertThat(ex.getMessage()).contains("unauthenticated");
        verify(notificationMapper, never()).selectPage(any(), any());
    }

    @Test
    void listInvalidPrincipalThrowsInvalidToken() {
        AuthContext.set(new UserPrincipal(USER, "not-number", "300", "林晓彤", "a@example.com",
                Set.of("EMPLOYEE"), Set.of(), 0));

        BizException ex = biz(() -> service.list(null, null, null, null, null, null), "A0202");

        assertThat(ex.getMessage()).contains("tenantId");
    }

    @Test
    void listRejectsInvalidReadStatus() {
        BizException ex = biz(() -> service.list("BAD", null, null, null, null, null), "A0402");
        assertThat(ex.getMessage()).contains("invalid readStatus");
    }

    @Test
    void listRejectsInvalidMessageType() {
        BizException ex = biz(() -> service.list(null, "BAD", null, null, null, null), "A0402");
        assertThat(ex.getMessage()).contains("invalid messageType");
    }

    @Test
    void listRejectsUnsupportedSortBy() {
        BizException ex = biz(() -> service.list(null, null, null, null, "updatedAt", null), "A0402");
        assertThat(ex.getMessage()).contains("unsupported sortBy");
    }

    @Test
    void listRejectsInvalidSortOrder() {
        BizException ex = biz(() -> service.list(null, null, null, null, null, "RANDOM"), "A0402");
        assertThat(ex.getMessage()).contains("invalid sortOrder");
    }

    @Test
    void listRejectsOutOfRangePageSize() {
        assertThat(biz(() -> service.list(null, null, null, 0, null, null), "A0403").getMessage())
                .contains("pageSize");
        assertThat(biz(() -> service.list(null, null, null, 101, null, null), "A0403").getMessage())
                .contains("pageSize");
    }

    @Test
    void listMapsRecordsAndAppliesFilters() {
        Notification n1 = notification(501L, "[\"IN_APP\",\"EMAIL\"]");

        when(notificationMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Notification> page = inv.getArgument(0);
            page.setTotal(1);
            page.setRecords(List.of(n1));
            return page;
        });

        PageResult<NotificationView> result = service.list("UNREAD", "TASK_PROGRESS", 1, 20, "createdAt", "ASC");

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(20);
        assertThat(result.getPages()).isEqualTo(1);
        assertThat(result.getList()).hasSize(1);
        NotificationView view = result.getList().get(0);
        assertThat(view.notificationId()).isEqualTo("501");
        assertThat(view.messageType()).isEqualTo("TASK_PROGRESS");
        assertThat(view.title()).isEqualTo("任务进度");
        assertThat(view.content()).isEqualTo("内容");
        assertThat(view.bizType()).isEqualTo("TASK");
        assertThat(view.bizId()).isEqualTo("9001");
        assertThat(view.readStatus()).isEqualTo("UNREAD");
        assertThat(view.channels()).containsExactly("IN_APP", "EMAIL");
        assertThat(view.createdAt()).isEqualTo("2026-12-25 10:00:00");
        assertThat(view.readAt()).isEqualTo("");
    }

    @Test
    void listDefaultsPageAndPageSizeAndMapsNullFields() {
        Notification n = new Notification();
        n.setId(9L);
        n.setChannels(null);
        n.setCreatedAt(null);
        n.setReadStatus(null);

        when(notificationMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Notification> page = inv.getArgument(0);
            page.setTotal(1);
            page.setRecords(List.of(n));
            return page;
        });

        PageResult<NotificationView> result = service.list(null, null, null, null, null, null);

        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(20);
        NotificationView view = result.getList().get(0);
        assertThat(view.notificationId()).isEqualTo("9");
        assertThat(view.messageType()).isEqualTo("");
        assertThat(view.title()).isEqualTo("");
        assertThat(view.content()).isEqualTo("");
        assertThat(view.bizType()).isEqualTo("");
        assertThat(view.bizId()).isEqualTo("");
        assertThat(view.readStatus()).isEqualTo("");
        assertThat(view.channels()).isEmpty();
        assertThat(view.createdAt()).isEqualTo("");
        assertThat(view.readAt()).isEqualTo("");
    }

    @Test
    void listMapsMalformedChannelsToEmpty() {
        Notification invalidJson = notification(1L, "{bad");
        Notification nonArray = notification(2L, "{\"a\":1}");
        Notification empty = notification(3L, "   ");
        Notification withNumbers = notification(4L, "[1, \"A\"]");

        when(notificationMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Notification> page = inv.getArgument(0);
            page.setTotal(4);
            page.setRecords(List.of(invalidJson, nonArray, empty, withNumbers));
            return page;
        });

        PageResult<NotificationView> result = service.list(null, null, 1, 20, null, "DESC");

        assertThat(result.getList()).extracting(NotificationView::channels)
                .containsExactly(List.of(), List.of(), List.of(), List.of("1", "A"));
    }

    @Test
    void listClampsPageToLastPageWhenRequestedBeyondTotalPages() {
        List<Integer> requestedPages = new ArrayList<>();
        when(notificationMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Notification> page = inv.getArgument(0);
            requestedPages.add((int) page.getCurrent());
            page.setTotal(25);
            page.setRecords(List.of(notification(501L, "[]")));
            return page;
        });

        PageResult<NotificationView> result = service.list(null, null, 5, 20, null, null);

        assertThat(requestedPages).containsExactly(5, 2);
        assertThat(result.getPageNum()).isEqualTo(2);
        assertThat(result.getPageSize()).isEqualTo(20);
        assertThat(result.getPages()).isEqualTo(2);
        verify(notificationMapper, times(2)).selectPage(any(Page.class), any());
    }

    @Test
    void listZeroPageNumDefaultsToOneAndDescOrderAccepted() {
        when(notificationMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Notification> page = inv.getArgument(0);
            page.setTotal(0);
            page.setRecords(List.of());
            return page;
        });

        PageResult<NotificationView> result = service.list(null, null, 0, 10, "createdAt", "desc");

        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getList()).isEmpty();
    }

    @Test
    void listNegativePageNumFallsBackToOne() {
        when(notificationMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> {
            Page<Notification> page = inv.getArgument(0);
            page.setTotal(0);
            page.setRecords(List.of());
            return page;
        });

        PageResult<NotificationView> result = service.list("READ", "SYSTEM", -3, 15, null, "ASC");

        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(15);
    }

    // ------------------------------------------------------------------ markRead

    @Test
    void markReadUnauthenticatedWhenNoPrincipal() {
        AuthContext.clear();

        assertThat(biz(() -> service.markRead(new ReadFlagsRequest("READ", List.of("1"), false)), "A0201")).isNotNull();
        verify(notificationMapper, never()).update(any(), any());
    }

    @Test
    void markReadRejectsNullRequest() {
        BizException ex = biz(() -> service.markRead(null), "A0401");
        assertThat(ex.getMessage()).contains("request body is required");
    }

    @Test
    void markReadRejectsBlankStatus() {
        BizException ex = biz(() -> service.markRead(new ReadFlagsRequest(" ", null, true)), "A0401");
        assertThat(ex.getMessage()).contains("readStatus is required");
    }

    @Test
    void markReadRejectsNonReadStatus() {
        BizException ex = biz(() -> service.markRead(new ReadFlagsRequest("UNREAD", null, true)), "A0403");
        assertThat(ex.getMessage()).contains("only supports READ");
    }

    @Test
    void markReadRejectsMarkAllWithIds() {
        BizException ex = biz(() -> service.markRead(new ReadFlagsRequest("READ", List.of("1"), true)), "A0402");
        assertThat(ex.getMessage()).contains("mutually exclusive");
    }

    @Test
    void markReadRejectsMissingIdsWhenNotMarkAll() {
        BizException ex = biz(() -> service.markRead(new ReadFlagsRequest("READ", null, false)), "A0401");
        assertThat(ex.getMessage()).contains("notificationIds or markAll is required");
        BizException ex2 = biz(() -> service.markRead(new ReadFlagsRequest("READ", List.of(), null)), "A0401");
        assertThat(ex2.getMessage()).contains("notificationIds or markAll is required");
    }

    @Test
    void markReadRejectsTooManyIds() {
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= 101; i++) {
            ids.add(String.valueOf(i));
        }
        BizException ex = biz(() -> service.markRead(new ReadFlagsRequest("READ", ids, false)), "A0403");
        assertThat(ex.getMessage()).contains("at most 100 ids");
    }

    @Test
    void markReadRejectsInvalidId() {
        BizException ex = biz(() -> service.markRead(new ReadFlagsRequest("READ", List.of("abc"), false)), "A0402");
        assertThat(ex.getMessage()).contains("invalid notificationId: abc");
    }

    @Test
    void markReadUpdatesSpecifiedIdsAndReturnsCount() {
        when(notificationMapper.update(isNull(), any())).thenReturn(2);

        ReadFlagsResponse response = service.markRead(
                new ReadFlagsRequest("READ", List.of("501", "502", "501"), false));

        assertThat(response.updatedCount()).isEqualTo(2);
        verify(notificationMapper).update(isNull(), any());
    }

    @Test
    void markReadWithMarkAllDoesNotFilterIds() {
        when(notificationMapper.update(isNull(), any())).thenReturn(5);

        ReadFlagsResponse response = service.markRead(new ReadFlagsRequest("READ", null, true));

        assertThat(response.updatedCount()).isEqualTo(5);
        verify(notificationMapper).update(isNull(), any());
    }

    @Test
    void markReadWithEmptyListAndMarkAllTrueSucceeds() {
        when(notificationMapper.update(isNull(), any())).thenReturn(0);

        ReadFlagsResponse response = service.markRead(new ReadFlagsRequest("READ", List.of(), true));

        assertThat(response.updatedCount()).isZero();
    }

    @Test
    void markReadInvalidUserPrincipalThrowsInvalidToken() {
        AuthContext.set(new UserPrincipal("bad-id", TENANT, "300", "林晓彤", "a@example.com",
                Set.of("EMPLOYEE"), Set.of(), 0));

        BizException ex = biz(() -> service.markRead(new ReadFlagsRequest("READ", List.of("1"), true)), "A0202");
        assertThat(ex.getMessage()).contains("userId");
    }
}
