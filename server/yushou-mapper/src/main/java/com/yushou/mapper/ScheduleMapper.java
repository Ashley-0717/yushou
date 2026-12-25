package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Schedule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 第十一章日程管理：schedule 表访问（11.4 列表 / 11.5 详情 / 11.1/11.2/11.6/11.8 冲突检测）。
 *
 * <p>可见性口径：组织者或参会人（attendees JSONB 数组元素 userId 匹配）可见；
 * 他人日程不返回任何细节，仅通过 11.8 忙闲接口给出占用时段。
 * attendees / reminder_minutes 为 jsonb，这里统一用 ::text 读取为 JSON 字符串。</p>
 */
@Mapper
public interface ScheduleMapper extends BaseMapper<Schedule> {

    /** 可见性条件：本人组织或本人参会（配合 #{} 参数 userId / userIdText）。 */
    String VISIBLE_CONDITION = """
            (s.organizer_id = #{userId}
             OR EXISTS (SELECT 1 FROM jsonb_array_elements(s.attendees) a WHERE a->>'userId' = #{userIdText}))
            """;

    String COLUMNS = """
            id, tenant_id, organizer_id, organizer_name, title, start_time, end_time, location,
            room_id, room_name, attendees::text AS attendees, reminder_minutes::text AS reminder_minutes,
            source, external_event_id, sync_status, status, source_draft_id, version, created_at, updated_at
            """;

    @Select("SELECT " + COLUMNS + " FROM schedule WHERE id = #{id} AND tenant_id = #{tenantId}")
    Schedule selectByIdAndTenant(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 11.4 列表总数：当前用户可见且与查询区间有交集的 ACTIVE 日程。 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM schedule s
            WHERE s.tenant_id = #{tenantId}
              AND s.status = 'ACTIVE'
              AND s.start_time &lt; #{rangeEnd} AND s.end_time &gt; #{rangeStart}
              AND """ + VISIBLE_CONDITION + """
            </script>
            """)
    long countVisible(@Param("tenantId") long tenantId,
                      @Param("userId") long userId,
                      @Param("userIdText") String userIdText,
                      @Param("rangeStart") OffsetDateTime rangeStart,
                      @Param("rangeEnd") OffsetDateTime rangeEnd);

    /** 11.4 列表分页（按 start_time 升/降序 + id 兜底稳定排序）。 */
    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
             FROM schedule s
            WHERE s.tenant_id = #{tenantId}
              AND s.status = 'ACTIVE'
              AND s.start_time &lt; #{rangeEnd} AND s.end_time &gt; #{rangeStart}
              AND """ + VISIBLE_CONDITION + """
            ORDER BY s.start_time
              <choose><when test="asc">ASC</when><otherwise>DESC</otherwise></choose>,
              s.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Schedule> selectVisiblePage(@Param("tenantId") long tenantId,
                                     @Param("userId") long userId,
                                     @Param("userIdText") String userIdText,
                                     @Param("rangeStart") OffsetDateTime rangeStart,
                                     @Param("rangeEnd") OffsetDateTime rangeEnd,
                                     @Param("asc") boolean asc,
                                     @Param("limit") int limit,
                                     @Param("offset") long offset);

    /**
     * 冲突检测内部数据：指定用户在时间区间内已有 ACTIVE 日程（本人组织或参会）。
     *
     * @param userIds           仅数字 userId 字符串（调用方已过滤）
     * @param excludeScheduleId 修改日程时排除自身，可空
     */
    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
             FROM schedule s
            WHERE s.tenant_id = #{tenantId}
              AND s.status = 'ACTIVE'
              AND s.start_time &lt; #{endTime} AND s.end_time &gt; #{startTime}
              <if test="excludeScheduleId != null"> AND s.id &lt;&gt; #{excludeScheduleId}</if>
              AND (
                s.organizer_id IN
                <foreach collection="userIds" item="uid" open="(" separator="," close=")">CAST(#{uid} AS BIGINT)</foreach>
                OR EXISTS (
                  SELECT 1 FROM jsonb_array_elements(s.attendees) a
                  WHERE a->>'userId' IN
                  <foreach collection="userIds" item="uid" open="(" separator="," close=")">#{uid}</foreach>
                )
              )
            </script>
            """)
    List<Schedule> selectOverlappingForUsers(@Param("tenantId") long tenantId,
                                             @Param("userIds") Collection<String> userIds,
                                             @Param("excludeScheduleId") Long excludeScheduleId,
                                             @Param("startTime") OffsetDateTime startTime,
                                             @Param("endTime") OffsetDateTime endTime);
}
