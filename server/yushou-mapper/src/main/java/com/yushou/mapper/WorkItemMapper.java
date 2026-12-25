package com.yushou.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.WorkItem;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkItemMapper extends BaseMapper<WorkItem> {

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
