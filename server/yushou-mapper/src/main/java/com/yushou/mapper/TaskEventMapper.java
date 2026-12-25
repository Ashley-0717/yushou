package com.yushou.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.yushou.model.entity.TaskEvent;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 任务事件流（task_event）：只追加，id 单调递增供 SSE 重放（Last-Event-ID）。
 */
@Mapper
public interface TaskEventMapper {

    @Insert("""
            INSERT INTO task_event (tenant_id, task_id, event_type, payload, created_at)
            VALUES (#{tenantId}, #{taskId}, #{eventType}, CAST(#{payload} AS jsonb), now())
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insertEvent(TaskEvent record);

    @Select("SELECT * FROM task_event WHERE task_id = #{taskId} AND tenant_id = #{tenantId} ORDER BY id")
    List<TaskEvent> selectByTask(@Param("taskId") long taskId, @Param("tenantId") long tenantId);

    @Select("""
            <script>
            SELECT * FROM task_event
            WHERE task_id = #{taskId} AND tenant_id = #{tenantId}
              <if test="afterId != null"> AND id &gt; #{afterId} </if>
            ORDER BY id ASC
            LIMIT #{limit}
            </script>
            """)
    List<TaskEvent> selectAfter(@Param("taskId") long taskId, @Param("tenantId") long tenantId,
                                      @Param("afterId") Long afterId, @Param("limit") int limit);
}
