package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.WorkItemComment;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 第十二章任务协同：work_item_comment 表访问（12.5 评论数 / 12.7 状态变更说明 / 12.9 评论列表 /
 * 12.10 添加评论）。
 *
 * <p>逻辑删除列 deleted_at 由自定义 SQL 显式过滤。</p>
 */
@Mapper
public interface WorkItemCommentMapper extends BaseMapper<WorkItemComment> {

    String COLUMNS = "id, tenant_id, work_item_id, author_id, author_name, content, created_at, deleted_at";

    /** 12.5 详情 / 12.9：待办未删除评论数。 */
    @Select("""
            SELECT COUNT(*) FROM work_item_comment
            WHERE tenant_id = #{tenantId} AND work_item_id = #{workItemId} AND deleted_at IS NULL
            """)
    long countByWorkItem(@Param("tenantId") long tenantId, @Param("workItemId") long workItemId);

    /** 12.9 评论分页（按 created_at 升/降序 + id 兜底稳定排序）。 */
    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
             FROM work_item_comment
            WHERE tenant_id = #{tenantId} AND work_item_id = #{workItemId} AND deleted_at IS NULL
            ORDER BY created_at <choose><when test="asc">ASC</when><otherwise>DESC</otherwise></choose>,
                     id <choose><when test="asc">ASC</when><otherwise>DESC</otherwise></choose>
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<WorkItemComment> selectPage(@Param("tenantId") long tenantId,
                                     @Param("workItemId") long workItemId,
                                     @Param("asc") boolean asc,
                                     @Param("limit") int limit,
                                     @Param("offset") long offset);

    /** 12.7 / 12.10 新增评论。 */
    @Insert("""
            INSERT INTO work_item_comment
              (id, tenant_id, work_item_id, author_id, author_name, content, created_at, deleted_at)
            VALUES
              (#{c.id}, #{c.tenantId}, #{c.workItemId}, #{c.authorId}, #{c.authorName}, #{c.content},
               #{c.createdAt,jdbcType=TIMESTAMP}, #{c.deletedAt,jdbcType=TIMESTAMP})
            """)
    int insertComment(@Param("c") WorkItemComment comment);
}
