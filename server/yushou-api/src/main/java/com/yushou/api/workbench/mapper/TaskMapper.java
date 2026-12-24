package com.yushou.api.workbench.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Task;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface TaskMapper extends BaseMapper<Task> {

    /**
     * 部门（deptId 为空时整个租户）范围内进行中的任务数，用于 deptMetrics.activeTaskCount。
     */
    @Select("""
            <script>
            SELECT COUNT(*) FROM task t
            <if test="deptId != null">
            JOIN app_user u ON u.id = t.user_id AND u.tenant_id = t.tenant_id AND u.deleted_at IS NULL
            </if>
            WHERE t.tenant_id = #{tenantId}
              AND t.status IN ('CREATED', 'PLANNING', 'RUNNING', 'WAITING_CONFIRM', 'PAUSED')
            <if test="deptId != null"> AND u.dept_id = #{deptId}</if>
            </script>
            """)
    long countActive(@Param("tenantId") long tenantId, @Param("deptId") Long deptId);

    /**
     * 部门（deptId 为空时整个租户）范围内已结束任务的成功/总数，用于计算 deptMetrics.deptTaskCompletionRate。
     */
    @Select("""
            <script>
            SELECT COUNT(*) FILTER (WHERE t.status = 'SUCCEEDED') AS succeeded,
                   COUNT(*) AS total
            FROM task t
            <if test="deptId != null">
            JOIN app_user u ON u.id = t.user_id AND u.tenant_id = t.tenant_id AND u.deleted_at IS NULL
            </if>
            WHERE t.tenant_id = #{tenantId}
              AND t.status IN ('SUCCEEDED', 'FAILED', 'CANCELLED')
            <if test="deptId != null"> AND u.dept_id = #{deptId}</if>
            </script>
            """)
    TaskCompletionStats completionStats(@Param("tenantId") long tenantId, @Param("deptId") Long deptId);
}
