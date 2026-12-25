package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Meeting;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 第十章会议纪要：meeting 表访问。
 *
 * <p>可见性口径（10.2/10.3）：创建者、主持人或参会人（participants JSONB 数组元素 userId 匹配）可见；
 * 逻辑删除列 deleted_at 由自定义 SQL 显式过滤。</p>
 */
@Mapper
public interface MeetingMapper extends BaseMapper<Meeting> {

    String VISIBLE_CONDITION = """
            (m.creator_id = #{userId} OR m.host_id = #{userId}
             OR EXISTS (SELECT 1 FROM jsonb_array_elements(m.participants) p
                        WHERE p->>'userId' = #{userIdText}))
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
            WHERE m.tenant_id = #{tenantId} AND m.deleted_at IS NULL
              AND """ + VISIBLE_CONDITION + """
              <if test="keywordPattern != null"> AND m.title ILIKE #{keywordPattern} ESCAPE '!'</if>
              <if test="status != null"> AND m.status = #{status}</if>
              <if test="startFrom != null"> AND m.start_time &gt;= #{startFrom}</if>
              <if test="startTo != null"> AND m.start_time &lt;= #{startTo}</if>
            ORDER BY
              <choose>
                <when test="sortBy == 'createdAt'">m.created_at</when>
                <otherwise>m.start_time</otherwise>
              </choose>
              <choose><when test="asc">ASC</when><otherwise>DESC</otherwise></choose>,
              m.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Meeting> selectVisiblePage(@Param("tenantId") long tenantId,
                                    @Param("userId") long userId,
                                    @Param("userIdText") String userIdText,
                                    @Param("keywordPattern") String keywordPattern,
                                    @Param("status") String status,
                                    @Param("startFrom") OffsetDateTime startFrom,
                                    @Param("startTo") OffsetDateTime startTo,
                                    @Param("sortBy") String sortBy,
                                    @Param("asc") boolean asc,
                                    @Param("limit") int limit,
                                    @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM meeting m
            WHERE m.tenant_id = #{tenantId} AND m.deleted_at IS NULL
              AND """ + VISIBLE_CONDITION + """
              <if test="keywordPattern != null"> AND m.title ILIKE #{keywordPattern} ESCAPE '!'</if>
              <if test="status != null"> AND m.status = #{status}</if>
              <if test="startFrom != null"> AND m.start_time &gt;= #{startFrom}</if>
              <if test="startTo != null"> AND m.start_time &lt;= #{startTo}</if>
            </script>
            """)
    long countVisible(@Param("tenantId") long tenantId,
                      @Param("userId") long userId,
                      @Param("userIdText") String userIdText,
                      @Param("keywordPattern") String keywordPattern,
                      @Param("status") String status,
                      @Param("startFrom") OffsetDateTime startFrom,
                      @Param("startTo") OffsetDateTime startTo);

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
