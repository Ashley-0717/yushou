package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.WorkItem;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 第十二章任务协同：work_item 表访问（12.1 列表 / 12.2 创建 / 12.3 看板 / 12.5 详情 /
 * 12.6 修改 / 12.7 状态 / 12.8 逻辑删除 / 12.11 同步确认单）。
 *
 * <p>数据范围口径（12.1/12.3）：
 * mine = 我负责或我创建；dept = 部门成员负责或创建（部门由服务层校验角色后传入）；
 * all = 本租户全部（仅管理员，服务层校验角色）。deleted_at 由自定义 SQL 显式过滤。</p>
 */
@Mapper
public interface WorkItemMapper extends BaseMapper<WorkItem> {

    String COLUMNS = """
            id, tenant_id, title, description, status, priority, owner_id, owner_name,
            creator_id, creator_name, due_time, source_type, source_id, external_task_id,
            sync_status, completed_at, version, created_at, updated_at, deleted_at
            """;

    /** 数据范围条件：配合 #{} 参数 view / userId / tenantId / deptId。 */
    String SCOPE_CONDITION = """
            <choose>
              <when test="view == 'mine'"> AND (w.owner_id = #{userId} OR w.creator_id = #{userId})</when>
              <when test="view == 'dept'"> AND (
                w.owner_id IN (SELECT u.id FROM app_user u
                               WHERE u.tenant_id = #{tenantId} AND u.dept_id = #{deptId} AND u.deleted_at IS NULL)
                OR w.creator_id IN (SELECT u.id FROM app_user u
                                    WHERE u.tenant_id = #{tenantId} AND u.dept_id = #{deptId} AND u.deleted_at IS NULL))
              </when>
              <otherwise></otherwise>
            </choose>
            """;

    /** 列表过滤条件：重复 status、priority、ownerId、dueBefore、keyword（ILIKE ESCAPE '!'）。 */
    String FILTER_CONDITION = """
            <if test="statuses != null and statuses.size() > 0">
              AND w.status IN
              <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
            </if>
            <if test="priority != null and priority != ''"> AND w.priority = #{priority}</if>
            <if test="ownerId != null"> AND w.owner_id = #{ownerId}</if>
            <if test="dueBefore != null"> AND w.due_time IS NOT NULL AND w.due_time &lt; #{dueBefore}</if>
            <if test="keyword != null and keyword != ''">
              AND (w.title ILIKE #{keyword} ESCAPE '!' OR w.description ILIKE #{keyword} ESCAPE '!')
            </if>
            """;

    /** 12.5 详情 / 12.6 / 12.7 / 12.10 / 12.11：未删除的待办。 */
    @Select("SELECT " + COLUMNS + " FROM work_item w WHERE w.id = #{id} AND w.tenant_id = #{tenantId}"
            + " AND w.deleted_at IS NULL")
    WorkItem selectByIdAndTenant(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 12.8 删除幂等判断：包含已逻辑删除的行。 */
    @Select("SELECT " + COLUMNS + " FROM work_item w WHERE w.id = #{id} AND w.tenant_id = #{tenantId}")
    WorkItem selectAnyByIdAndTenant(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 12.1 列表总数。 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM work_item w
            WHERE w.tenant_id = #{tenantId} AND w.deleted_at IS NULL
            """ + SCOPE_CONDITION + FILTER_CONDITION + """
            </script>
            """)
    long countList(@Param("tenantId") long tenantId,
                   @Param("view") String view,
                   @Param("userId") long userId,
                   @Param("deptId") Long deptId,
                   @Param("statuses") List<String> statuses,
                   @Param("priority") String priority,
                   @Param("ownerId") Long ownerId,
                   @Param("dueBefore") OffsetDateTime dueBefore,
                   @Param("keyword") String keyword);

    /** 12.1 列表分页（page 已按总数 clamp；sortBy 仅 dueTime / createdAt / updatedAt）。 */
    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
             FROM work_item w
            WHERE w.tenant_id = #{tenantId} AND w.deleted_at IS NULL
            """ + SCOPE_CONDITION + FILTER_CONDITION + """
            ORDER BY
            <choose>
              <when test="sortBy == 'dueTime'">
                w.due_time <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose> NULLS LAST,
              </when>
              <when test="sortBy == 'updatedAt'">
                w.updated_at <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>,
              </when>
              <otherwise>
                w.created_at <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>,
              </otherwise>
            </choose>
            w.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<WorkItem> selectWorkItemList(@Param("tenantId") long tenantId,
                              @Param("view") String view,
                              @Param("userId") long userId,
                              @Param("deptId") Long deptId,
                              @Param("statuses") List<String> statuses,
                              @Param("priority") String priority,
                              @Param("ownerId") Long ownerId,
                              @Param("dueBefore") OffsetDateTime dueBefore,
                              @Param("keyword") String keyword,
                              @Param("sortBy") String sortBy,
                              @Param("sortOrder") String sortOrder,
                              @Param("limit") int limit,
                              @Param("offset") long offset);

    /** 12.3 看板：范围内未删除且状态为 TODO/DOING/DONE 的全部待办（按截止时间升序，空值靠后）。 */
    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
             FROM work_item w
            WHERE w.tenant_id = #{tenantId} AND w.deleted_at IS NULL
              AND w.status IN ('TODO', 'DOING', 'DONE')
            """ + SCOPE_CONDITION + """
            ORDER BY w.due_time ASC NULLS LAST, w.created_at DESC, w.id DESC
            </script>
            """)
    List<WorkItem> selectBoardItems(@Param("tenantId") long tenantId,
                                    @Param("view") String view,
                                    @Param("userId") long userId,
                                    @Param("deptId") Long deptId);

    /** 12.2 创建待办（status=TODO、syncStatus=NOT_SYNCED、sourceType=MANUAL、version=0）。 */
    @Insert("""
            INSERT INTO work_item
              (id, tenant_id, title, description, status, priority, owner_id, owner_name,
               creator_id, creator_name, due_time, source_type, source_id, external_task_id,
               sync_status, completed_at, version, created_at, updated_at, deleted_at)
            VALUES
              (#{w.id}, #{w.tenantId}, #{w.title}, #{w.description}, #{w.status}, #{w.priority},
               #{w.ownerId,jdbcType=BIGINT}, #{w.ownerName},
               #{w.creatorId}, #{w.creatorName}, #{w.dueTime,jdbcType=TIMESTAMP}, #{w.sourceType},
               #{w.sourceId,jdbcType=BIGINT}, #{w.externalTaskId}, #{w.syncStatus},
               #{w.completedAt,jdbcType=TIMESTAMP}, #{w.version},
               #{w.createdAt,jdbcType=TIMESTAMP}, #{w.updatedAt,jdbcType=TIMESTAMP},
               #{w.deletedAt,jdbcType=TIMESTAMP})
            """)
    int insertWorkItem(@Param("w") WorkItem item);

    /** 12.6 / 12.7 乐观锁更新（version 匹配才更新并 version+1），返回 0 表示版本冲突 A0430。 */
    @Update("""
            UPDATE work_item
               SET title = #{w.title},
                   description = #{w.description},
                   status = #{w.status},
                   priority = #{w.priority},
                   owner_id = #{w.ownerId,jdbcType=BIGINT},
                   owner_name = #{w.ownerName},
                   due_time = #{w.dueTime,jdbcType=TIMESTAMP},
                   sync_status = #{w.syncStatus},
                   completed_at = #{w.completedAt,jdbcType=TIMESTAMP},
                   version = version + 1,
                   updated_at = #{w.updatedAt,jdbcType=TIMESTAMP}
             WHERE id = #{w.id} AND tenant_id = #{w.tenantId}
               AND version = #{expectedVersion} AND deleted_at IS NULL
            """)
    int updateWithVersion(@Param("w") WorkItem item, @Param("expectedVersion") int expectedVersion);

    /** 12.11 确认执行回写飞书任务 ID 与同步状态（不改业务字段与 version，避免干扰用户编辑的乐观锁）。 */
    @Update("""
            UPDATE work_item
               SET external_task_id = #{externalTaskId},
                   sync_status = #{syncStatus},
                   updated_at = #{now,jdbcType=TIMESTAMP}
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateSyncResult(@Param("id") long id, @Param("tenantId") long tenantId,
                         @Param("externalTaskId") String externalTaskId,
                         @Param("syncStatus") String syncStatus,
                         @Param("now") OffsetDateTime now);

    /** 12.8 逻辑删除（幂等：已删除行保留原 deleted_at）。 */    @Update("""
            UPDATE work_item
               SET deleted_at = COALESCE(deleted_at, #{now,jdbcType=TIMESTAMP}),
                   updated_at = #{now,jdbcType=TIMESTAMP}
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int softDelete(@Param("id") long id, @Param("tenantId") long tenantId, @Param("now") OffsetDateTime now);

    /**
     * 部门（deptId 为空时整个租户）范围内已逾期且未完成的待办数，用于 deptMetrics.overdueCount。
     */
    @Select("""
            <script>
            SELECT COUNT(*) FROM work_item w
            JOIN app_user u ON u.id = w.owner_id AND u.tenant_id = w.tenant_id AND u.deleted_at IS NULL
            WHERE w.tenant_id = #{tenantId}
              AND w.status IN ('TODO', 'DOING')
              AND w.due_time IS NOT NULL
              AND w.due_time &lt; now()
              AND w.deleted_at IS NULL
            <if test="deptId != null"> AND u.dept_id = #{deptId}</if>
            </script>
            """)
    long countOverdueInScope(@Param("tenantId") long tenantId, @Param("deptId") Long deptId);
}
