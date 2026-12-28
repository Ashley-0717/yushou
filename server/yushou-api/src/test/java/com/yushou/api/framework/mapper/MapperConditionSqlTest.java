package com.yushou.api.framework.mapper;

import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.MeetingMapper;
import com.yushou.mapper.ScheduleMapper;
import com.yushou.mapper.WorkItemMapper;
import com.yushou.mapper.condition.MeetingListCondition;
import com.yushou.mapper.condition.ScheduleCalendarCondition;
import com.yushou.mapper.condition.ScheduleListCondition;
import com.yushou.mapper.condition.ScheduleOverlapQuery;
import com.yushou.mapper.condition.WorkItemListCondition;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 防回归：列表/冲突查询统一改为条件对象（{@code @Param("q")}）后，
 * 动态 SQL 的 OGNL 判断（{@code <if>/<choose>/<foreach>}）与 {@code #{q.xxx}} 属性解析必须正常。
 */
class MapperConditionSqlTest {

    private static final OffsetDateTime START = OffsetDateTime.of(2026, 12, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime END = OffsetDateTime.of(2026, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void meetingListConditionRendersAllDynamicBranches() {
        Configuration configuration = new Configuration();
        configuration.addMapper(MeetingMapper.class);

        MeetingListCondition full = new MeetingListCondition(7L, 1001L, "1001", false, "%评审%", "CREATED",
                START, END, "createdAt", true, 20, 40L);
        BoundSql pageSql = boundSql(configuration, MeetingMapper.class, "selectVisiblePage", full);

        assertThat(pageSql.getSql())
                .contains("m.tenant_id = ?")
                .contains("m.title ILIKE ? ESCAPE '!'")
                .contains("m.status = ?")
                .contains("m.start_time >= ?")
                .contains("m.start_time <= ?")
                .containsPattern("ORDER BY\\s+m\\.created_at\\s+ASC")
                .contains("LIMIT ? OFFSET ?");
        assertAllConditionParametersResolve(configuration, pageSql, full);

        // 空条件：<if> 分支全部跳过；默认按 start_time 降序
        MeetingListCondition bare = new MeetingListCondition(7L, 1001L, "1001", false, null, null,
                null, null, null, false, 20, 0L);
        BoundSql bareCountSql = boundSql(configuration, MeetingMapper.class, "countVisible", bare);
        assertThat(bareCountSql.getSql())
                .doesNotContain("ILIKE")
                .doesNotContain("m.status")
                .doesNotContain("m.start_time >=");
        assertAllConditionParametersResolve(configuration, bareCountSql, bare);

        assertThat(boundSql(configuration, MeetingMapper.class, "selectVisiblePage", bare).getSql())
                .containsPattern("ORDER BY\\s+m\\.start_time\\s+DESC");

        // allScope=true：数据范围为全租户，可见条件替换为 TRUE，不再按创建人/主持人/参会人过滤
        MeetingListCondition allScope = new MeetingListCondition(7L, 1001L, "1001", true, null, null,
                null, null, null, false, 20, 0L);
        BoundSql allSql = boundSql(configuration, MeetingMapper.class, "countVisible", allScope);
        assertThat(allSql.getSql())
                .contains("TRUE")
                .doesNotContain("m.creator_id")
                .doesNotContain("m.participants");
        assertAllConditionParametersResolve(configuration, allSql, allScope);
    }

    @Test
    void workItemListConditionRendersScopeFilterSortAndBoard() {
        Configuration configuration = new Configuration();
        configuration.addMapper(WorkItemMapper.class);

        WorkItemListCondition mine = new WorkItemListCondition(7L, "mine", 1001L, null,
                List.of("TODO", "DOING"), "HIGH", 2002L, START, END, "%周报%",
                "dueTime", "ASC", 20, 0L);
        BoundSql listSql = boundSql(configuration, WorkItemMapper.class, "selectWorkItemList", mine);

        assertThat(listSql.getSql())
                .contains("w.owner_id = ?")
                .containsPattern("w\\.status IN\\s+\\(\\s*\\?\\s*,\\s*\\?\\s*\\)")
                .contains("w.priority = ?")
                .contains("w.owner_id = ?")
                .contains("w.due_time IS NOT NULL AND w.due_time >= ?")
                .contains("w.due_time < ?")
                .contains("ILIKE ? ESCAPE '!'")
                .containsPattern("ORDER BY\\s+w\\.due_time\\s+ASC\\s+NULLS LAST")
                .contains("LIMIT ? OFFSET ?");
        assertAllConditionParametersResolve(configuration, listSql, mine);

        // dept 范围：走部门子查询，且没有 mine 的 owner_id 等值条件
        WorkItemListCondition dept = new WorkItemListCondition(7L, "dept", 1001L, 9001L,
                null, null, null, null, null, null, "updatedAt", "DESC", 10, 0L);
        BoundSql deptSql = boundSql(configuration, WorkItemMapper.class, "countList", dept);
        assertThat(deptSql.getSql())
                .contains("u.dept_id = ?")
                .doesNotContain("ILIKE")
                .doesNotContain("w.priority");
        assertAllConditionParametersResolve(configuration, deptSql, dept);

        WorkItemListCondition board = WorkItemListCondition.board(7L, "all", 1001L, null);
        BoundSql boardSql = boundSql(configuration, WorkItemMapper.class, "selectBoardItems", board);
        assertThat(boardSql.getSql())
                .contains("w.status IN ('TODO', 'DOING', 'DONE')")
                .doesNotContain("LIMIT");
        assertAllConditionParametersResolve(configuration, boardSql, board);
    }

    @Test
    void scheduleListAndOverlapConditionsRender() {
        Configuration configuration = new Configuration();
        configuration.addMapper(ScheduleMapper.class);

        ScheduleListCondition list = new ScheduleListCondition(7L, 1001L, "1001", false, START, END, true, 20, 0L);
        BoundSql listSql = boundSql(configuration, ScheduleMapper.class, "selectVisiblePage", list);
        assertThat(listSql.getSql())
                .contains("s.start_time < ?")
                .contains("s.end_time > ?")
                .containsPattern("ORDER BY\\s+s\\.start_time\\s+ASC")
                .contains("LIMIT ? OFFSET ?");
        assertAllConditionParametersResolve(configuration, listSql, list);

        // allScope=true：全租户可见，可见条件替换为 TRUE
        ScheduleListCondition allList = new ScheduleListCondition(7L, 1001L, "1001", true, START, END, true, 20, 0L);
        BoundSql allListSql = boundSql(configuration, ScheduleMapper.class, "countVisible", allList);
        assertThat(allListSql.getSql())
                .contains("TRUE")
                .doesNotContain("s.organizer_id")
                .doesNotContain("s.attendees");
        assertAllConditionParametersResolve(configuration, allListSql, allList);

        ScheduleOverlapQuery overlap = new ScheduleOverlapQuery(7L, List.of("1001", "1002"), 7001L,
                START, END);
        BoundSql overlapSql = boundSql(configuration, ScheduleMapper.class, "selectOverlappingForUsers", overlap);
        assertThat(overlapSql.getSql())
                .contains("s.id <> ?")
                .contains("CAST(? AS BIGINT)")
                .contains("a->>'userId' IN");
        // q.* 参数：tenantId / excludeScheduleId / startTime / endTime；userIds 走 foreach 展开
        assertThat(countQParameters(configuration, overlapSql, overlap)).isEqualTo(4);

        // 11.10 日历聚合：仅按 start_time 区间 + 可见性过滤，不过滤 status（CANCELLED 也返回）
        ScheduleCalendarCondition calendar = new ScheduleCalendarCondition(7L, 1001L, "1001", false, START, END, 500);
        BoundSql startSql = boundSql(configuration, ScheduleMapper.class, "selectCalendarStartTimes", calendar);
        assertThat(startSql.getSql())
                .contains("s.tenant_id = ?")
                .contains("s.start_time >= ?")
                .contains("s.start_time < ?")
                .contains("s.organizer_id = ?")
                .contains("a->>'userId' = ?")
                .doesNotContain("CANCELLED")
                .doesNotContain("s.status =")
                .doesNotContain("LIMIT");
        assertAllConditionParametersResolve(configuration, startSql, calendar);

        BoundSql itemsSql = boundSql(configuration, ScheduleMapper.class, "selectCalendarItems", calendar);
        assertThat(itemsSql.getSql())
                .contains("s.tenant_id = ?")
                .contains("s.start_time >= ?")
                .contains("s.start_time < ?")
                .contains("s.organizer_id = ?")
                .doesNotContain("s.status =")
                .contains("priority")
                .contains("description")
                .contains("ORDER BY s.start_time ASC, s.id ASC")
                .contains("LIMIT ?");
        assertAllConditionParametersResolve(configuration, itemsSql, calendar);
    }

    @Test
    void calendarInviteAndAttendeeRsvpSqlRender() {
        Configuration configuration = new Configuration();
        configuration.addMapper(ConfirmationMapper.class);
        configuration.addMapper(ScheduleMapper.class);

        BoundSql insertInvite = configuration.getMappedStatement(
                        ConfirmationMapper.class.getName() + ".insertCalendarInvite")
                .getBoundSql(Map.of("id", 1L, "tenantId", 2L, "requestedBy", 3L, "title", "日程邀请：周会",
                        "summary", "发起人：张三", "payload", "{}", "expiresAt", START));
        assertThat(insertInvite.getSql())
                .contains("INSERT INTO confirmation")
                .contains("'CALENDAR_INVITE'")
                .contains("'PENDING'");

        BoundSql cancelExcept = configuration.getMappedStatement(
                        ConfirmationMapper.class.getName() + ".cancelPendingCalendarInvitesExcept")
                .getBoundSql(Map.of("tenantId", 2L, "scheduleId", "7001", "keepUserIds", List.of(200L, 3001L)));
        assertThat(cancelExcept.getSql())
                .contains("confirmation_type = 'CALENDAR_INVITE'")
                .contains("payload->>'scheduleId' = ?")
                .contains("requested_by NOT IN")
                .containsPattern("\\(\\s*\\?\\s*,\\s*\\?\\s*\\)");

        BoundSql cancelAll = configuration.getMappedStatement(
                        ConfirmationMapper.class.getName() + ".cancelPendingCalendarInvites")
                .getBoundSql(Map.of("tenantId", 2L, "scheduleId", "7001"));
        assertThat(cancelAll.getSql())
                .contains("SET status = 'CANCELLED'")
                .doesNotContain("requested_by");

        BoundSql updateAttendees = configuration.getMappedStatement(
                        ScheduleMapper.class.getName() + ".updateAttendees")
                .getBoundSql(Map.of("id", 1L, "tenantId", 2L, "attendees", "[]", "now", START));
        assertThat(updateAttendees.getSql())
                .contains("attendees = CAST(? AS jsonb)")
                .contains("WHERE id = ? AND tenant_id = ?");
    }

    private static BoundSql boundSql(Configuration configuration, Class<?> mapper, String method,
                                     Object condition) {
        MappedStatement statement = configuration.getMappedStatement(mapper.getName() + "." + method);
        return statement.getBoundSql(Map.of("q", condition));
    }

    private static int countQParameters(Configuration configuration, BoundSql boundSql, Object condition) {
        MetaObject metaObject = configuration.newMetaObject(Map.of("q", condition));
        int resolved = 0;
        for (ParameterMapping mapping : boundSql.getParameterMappings()) {
            String property = mapping.getProperty();
            if (property.startsWith("q.")) {
                assertThat(metaObject.getValue(property)).as("参数 %s", property).isNotNull();
                resolved++;
            }
        }
        return resolved;
    }

    private static void assertAllConditionParametersResolve(Configuration configuration, BoundSql boundSql,
                                                            Object condition) {
        assertThat(countQParameters(configuration, boundSql, condition)).isPositive();
    }
}
