package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.mapper.condition.ScheduleCalendarCondition;
import com.yushou.mapper.condition.ScheduleListCondition;
import com.yushou.mapper.condition.ScheduleOverlapQuery;
import com.yushou.model.entity.Schedule;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 第十一章日程管理：schedule 表访问（11.4 列表 / 11.5 详情 / 11.1/11.2/11.6/11.8 冲突检测）。
 *
 * <p>可见性口径：组织者或参会人（attendees JSONB 数组元素 userId 匹配）可见；
 * 数据范围为全租户（q.allScope=true）的管理者/平台管理员可见租户内全部日程；
 * 他人日程不返回任何细节，仅通过 11.8 忙闲接口给出占用时段。
 * attendees / reminder_minutes 为 jsonb，这里统一用 ::text 读取为 JSON 字符串。</p>
 */
@Mapper
public interface ScheduleMapper extends BaseMapper<Schedule> {

    /** 可见性条件：本人组织或本人参会；数据范围为全租户（q.allScope=true）时可见租户内全部日程。 */
    String VISIBLE_CONDITION = """
            (<choose><when test="q.allScope">TRUE</when><otherwise>
             s.organizer_id = #{q.userId}
             OR EXISTS (SELECT 1 FROM jsonb_array_elements(s.attendees) a WHERE a->>'userId' = #{q.userIdText})
             </otherwise></choose>)
            """;

    String COLUMNS = """
            id, tenant_id, organizer_id, organizer_name, title, priority, description, start_time, end_time, location,
            room_id, room_name, attendees::text AS attendees, reminder_minutes::text AS reminder_minutes,
            source, external_event_id, sync_status, status, source_draft_id, version, created_at, updated_at
            """;

    @Select("SELECT " + COLUMNS + " FROM schedule WHERE id = #{id} AND tenant_id = #{tenantId}")
    Schedule selectByIdAndTenant(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 11.4 列表总数：当前用户可见且与查询区间有交集的 ACTIVE 日程。 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM schedule s
            WHERE s.tenant_id = #{q.tenantId}
              AND s.status = 'ACTIVE'
              AND s.start_time &lt; #{q.rangeEnd} AND s.end_time &gt; #{q.rangeStart}
              AND """ + VISIBLE_CONDITION + """
            </script>
            """)
    long countVisible(@Param("q") ScheduleListCondition condition);

    /** 日程提醒扫描：未结束且即将开始（查询窗口内）的 ACTIVE 日程。 */
    @Select("SELECT " + COLUMNS + " FROM schedule"
            + " WHERE status = 'ACTIVE' AND start_time <= #{until} AND end_time > #{now}")
    List<Schedule> selectForReminder(@Param("now") OffsetDateTime now, @Param("until") OffsetDateTime until);

    /** 11.4 列表分页（按 start_time 升/降序 + id 兜底稳定排序）。 */
    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
             FROM schedule s
            WHERE s.tenant_id = #{q.tenantId}
              AND s.status = 'ACTIVE'
              AND s.start_time &lt; #{q.rangeEnd} AND s.end_time &gt; #{q.rangeStart}
              AND """ + VISIBLE_CONDITION + """
            ORDER BY s.start_time
              <choose><when test="q.asc">ASC</when><otherwise>DESC</otherwise></choose>,
              s.id DESC
            LIMIT #{q.limit} OFFSET #{q.offset}
            </script>
            """)
    List<Schedule> selectVisiblePage(@Param("q") ScheduleListCondition condition);

    /**
     * 冲突检测内部数据：指定用户在时间区间内已有 ACTIVE 日程（本人组织或参会）。
     */
    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
             FROM schedule s
            WHERE s.tenant_id = #{q.tenantId}
              AND s.status = 'ACTIVE'
              AND s.start_time &lt; #{q.endTime} AND s.end_time &gt; #{q.startTime}
              <if test="q.excludeScheduleId != null"> AND s.id &lt;&gt; #{q.excludeScheduleId}</if>
              AND (
                s.organizer_id IN
                <foreach collection="q.userIds" item="uid" open="(" separator="," close=")">CAST(#{uid} AS BIGINT)</foreach>
                OR EXISTS (
                  SELECT 1 FROM jsonb_array_elements(s.attendees) a
                  WHERE a->>'userId' IN
                  <foreach collection="q.userIds" item="uid" open="(" separator="," close=")">#{uid}</foreach>
                )
              )
            </script>
            """)
    List<Schedule> selectOverlappingForUsers(@Param("q") ScheduleOverlapQuery query);

    /** 会议室冲突检测：同租户同会议室在时间区间内已有 ACTIVE 日程（不限组织者/参会人）。 */
    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
             FROM schedule s
            WHERE s.tenant_id = #{tenantId}
              AND s.status = 'ACTIVE'
              AND s.room_id = #{roomId} AND s.room_id &lt;&gt; ''
              AND s.start_time &lt; #{endTime} AND s.end_time &gt; #{startTime}
              <if test="excludeScheduleId != null"> AND s.id &lt;&gt; #{excludeScheduleId}</if>
            </script>
            """)
    List<Schedule> selectOverlappingForRoom(@Param("tenantId") long tenantId,
                                            @Param("roomId") String roomId,
                                            @Param("startTime") OffsetDateTime startTime,
                                            @Param("endTime") OffsetDateTime endTime,
                                            @Param("excludeScheduleId") Long excludeScheduleId);

    /** 11.3 确认执行幂等：同一草稿已转为日程时返回既有行。 */
    @Select("SELECT " + COLUMNS + " FROM schedule WHERE tenant_id = #{tenantId} AND source_draft_id = #{draftId}"
            + " ORDER BY id DESC LIMIT 1")
    Schedule selectBySourceDraftId(@Param("tenantId") long tenantId, @Param("draftId") long draftId);

    /** 11.3 确认执行成功：由草稿生成日程（attendees / reminder_minutes 为 jsonb）。 */
    @Insert("""
            INSERT INTO schedule
              (id, tenant_id, organizer_id, organizer_name, title, priority, description, start_time, end_time, location,
               room_id, room_name, attendees, reminder_minutes, source, external_event_id, sync_status,
               status, source_draft_id, version, created_at, updated_at)
            VALUES
              (#{s.id}, #{s.tenantId}, #{s.organizerId}, #{s.organizerName}, #{s.title},
               #{s.priority}, #{s.description},
               #{s.startTime,jdbcType=TIMESTAMP}, #{s.endTime,jdbcType=TIMESTAMP}, #{s.location},
               #{s.roomId}, #{s.roomName}, CAST(#{s.attendees} AS jsonb), CAST(#{s.reminderMinutes} AS jsonb),
               #{s.source}, #{s.externalEventId}, #{s.syncStatus}, #{s.status}, #{s.sourceDraftId,jdbcType=BIGINT},
               #{s.version}, #{s.createdAt,jdbcType=TIMESTAMP}, #{s.updatedAt,jdbcType=TIMESTAMP})
            """)
    int insertSchedule(@Param("s") Schedule schedule);

    /** 11.3 确认执行：日程已存在（幂等重放）时回写飞书事件、同步状态及确认单中的优先级/描述。 */
    @Update("""
            UPDATE schedule
               SET external_event_id = #{externalEventId},
                   priority = #{priority},
                   description = #{description},
                   sync_status = 'SYNCED',
                   version = version + 1,
                   updated_at = #{now,jdbcType=TIMESTAMP}
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int markCreatedSynced(@Param("id") long id, @Param("tenantId") long tenantId,
                          @Param("externalEventId") String externalEventId,
                          @Param("priority") String priority, @Param("description") String description,
                          @Param("now") OffsetDateTime now);

    /** 11.6 确认执行成功：回写日程修改内容与同步状态。 */
    @Update("""
            UPDATE schedule
               SET title = #{s.title},
                   priority = #{s.priority},
                   description = #{s.description},
                   start_time = #{s.startTime,jdbcType=TIMESTAMP},
                   end_time = #{s.endTime,jdbcType=TIMESTAMP},
                   location = #{s.location},
                   room_id = #{s.roomId},
                   room_name = #{s.roomName},
                   attendees = CAST(#{s.attendees} AS jsonb),
                   reminder_minutes = CAST(#{s.reminderMinutes} AS jsonb),
                   external_event_id = #{s.externalEventId},
                   sync_status = 'SYNCED',
                   version = version + 1,
                   updated_at = #{now,jdbcType=TIMESTAMP}
             WHERE id = #{s.id} AND tenant_id = #{s.tenantId} AND status = 'ACTIVE'
            """)
    int updateFromConfirmation(@Param("s") Schedule schedule, @Param("now") OffsetDateTime now);

    /** 参会人回复邀请（CALENDAR_INVITE 执行/拒绝）：仅回写 attendees 状态，不改版本号以免影响改期编辑。 */
    @Update("""
            UPDATE schedule
               SET attendees = CAST(#{attendees} AS jsonb),
                   updated_at = #{now,jdbcType=TIMESTAMP}
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int updateAttendees(@Param("id") long id, @Param("tenantId") long tenantId,
                        @Param("attendees") String attendees, @Param("now") OffsetDateTime now);

    /** 11.7 确认执行成功：取消日程并回写同步状态。 */    @Update("""
            UPDATE schedule
               SET status = 'CANCELLED',
                   sync_status = 'SYNCED',
                   version = version + 1,
                   updated_at = #{now,jdbcType=TIMESTAMP}
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int markCancelled(@Param("id") long id, @Param("tenantId") long tenantId,
                      @Param("now") OffsetDateTime now);

    /** 物理删除日程（详情页删除按钮使用；组织者/管理员可删）。 */
    @Delete("DELETE FROM schedule WHERE id = #{id} AND tenant_id = #{tenantId}")
    int deleteByIdAndTenant(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 飞书写操作失败：仅更新同步状态为 SYNC_FAILED，保留日程可重试。 */
    @Update("""
            UPDATE schedule
               SET sync_status = 'SYNC_FAILED',
                   version = version + 1,
                   updated_at = #{now,jdbcType=TIMESTAMP}
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int markSyncFailed(@Param("id") long id, @Param("tenantId") long tenantId,
                       @Param("now") OffsetDateTime now);

    // ===================================================================== 11.10 日历聚合

    /**
     * 11.10 日历区间内可见日程（含 ACTIVE 与 CANCELLED）的 start_time 列表（轻量列，用于统计与总数）。
     */
    @Select("""
            <script>
            SELECT s.start_time FROM schedule s
            WHERE s.tenant_id = #{q.tenantId}
              AND s.start_time &gt;= #{q.rangeStart} AND s.start_time &lt; #{q.rangeEnd}
              AND """ + VISIBLE_CONDITION + """
            ORDER BY s.start_time ASC, s.id ASC
            </script>
            """)
    List<OffsetDateTime> selectCalendarStartTimes(@Param("q") ScheduleCalendarCondition condition);

    /**
     * 11.10 日历区间内可见日程明细（按 start_time 升序，LIMIT #{q.limit}）。
     */
    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
             FROM schedule s
            WHERE s.tenant_id = #{q.tenantId}
              AND s.start_time &gt;= #{q.rangeStart} AND s.start_time &lt; #{q.rangeEnd}
              AND """ + VISIBLE_CONDITION + """
            ORDER BY s.start_time ASC, s.id ASC
            LIMIT #{q.limit}
            </script>
            """)
    List<Schedule> selectCalendarItems(@Param("q") ScheduleCalendarCondition condition);
}
