package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.mapper.condition.MeetingListCondition;
import com.yushou.model.entity.Meeting;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 第十章会议纪要：meeting 表访问。
 *
 * <p>可见性口径（10.2/10.3）：创建者、主持人或参会人（participants JSONB 数组元素 userId 匹配）可见；
 * 数据范围为全租户（q.allScope=true）时可见租户内全部会议；
 * 逻辑删除列 deleted_at 由自定义 SQL 显式过滤。</p>
 */
@Mapper
public interface MeetingMapper extends BaseMapper<Meeting> {

    String VISIBLE_CONDITION = """
            (<choose><when test="q.allScope">TRUE</when><otherwise>
             m.creator_id = #{q.userId} OR m.host_id = #{q.userId}
             OR EXISTS (SELECT 1 FROM jsonb_array_elements(m.participants) p
                        WHERE p->>'userId' = #{q.userIdText})
             </otherwise></choose>)
            """;

    @Select("""
            SELECT * FROM meeting m
            WHERE m.id = #{id} AND m.tenant_id = #{tenantId} AND m.deleted_at IS NULL
            """)
    Meeting selectActive(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 10.2 会议列表（page 已按总数 clamp，排序字段只接受 startTime / createdAt）。 */
    @Select("""
            <script>
            SELECT m.* FROM meeting m
            WHERE m.tenant_id = #{q.tenantId} AND m.deleted_at IS NULL
              AND """ + VISIBLE_CONDITION + """
              <if test="q.keywordPattern != null"> AND m.title ILIKE #{q.keywordPattern} ESCAPE '!'</if>
              <if test="q.status != null"> AND m.status = #{q.status}</if>
              <if test="q.startFrom != null"> AND m.start_time &gt;= #{q.startFrom}</if>
              <if test="q.startTo != null"> AND m.start_time &lt;= #{q.startTo}</if>
            ORDER BY
              <choose>
                <when test="q.sortBy == 'createdAt'">m.created_at</when>
                <otherwise>m.start_time</otherwise>
              </choose>
              <choose><when test="q.asc">ASC</when><otherwise>DESC</otherwise></choose>,
              m.id DESC
            LIMIT #{q.limit} OFFSET #{q.offset}
            </script>
            """)
    List<Meeting> selectVisiblePage(@Param("q") MeetingListCondition condition);

    @Select("""
            <script>
            SELECT COUNT(*) FROM meeting m
            WHERE m.tenant_id = #{q.tenantId} AND m.deleted_at IS NULL
              AND """ + VISIBLE_CONDITION + """
              <if test="q.keywordPattern != null"> AND m.title ILIKE #{q.keywordPattern} ESCAPE '!'</if>
              <if test="q.status != null"> AND m.status = #{q.status}</if>
              <if test="q.startFrom != null"> AND m.start_time &gt;= #{q.startFrom}</if>
              <if test="q.startTo != null"> AND m.start_time &lt;= #{q.startTo}</if>
            </script>
            """)
    long countVisible(@Param("q") MeetingListCondition condition);

    /** 11.5 日程详情反查关联会议：按 related_schedule_id 取最新一条未删除会议的 meetingId。 */
    @Select("""
            SELECT m.id FROM meeting m
            WHERE m.tenant_id = #{tenantId} AND m.related_schedule_id = #{scheduleId} AND m.deleted_at IS NULL
            ORDER BY m.created_at DESC, m.id DESC
            LIMIT 1
            """)
    Long selectLatestIdByRelatedScheduleId(@Param("tenantId") long tenantId, @Param("scheduleId") long scheduleId);

    /** 更新会议状态并重置失败原因（传 "{}" 表示清空）。 */
    @Update("""
            UPDATE meeting
               SET status = #{status},
                   failed_reason = CAST(#{failedReason} AS jsonb),
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateStatus(@Param("id") long id, @Param("tenantId") long tenantId,
                     @Param("status") String status, @Param("failedReason") String failedReason);
}
