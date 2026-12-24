package com.yushou.api.knowledge.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

/**
 * 任务中心 task 表的最小写入（本章知识库索引/删除传播产生异步任务凭据；任务中心完整能力在第十三章实现）。
 */
public interface TaskRecordMapper {

    @Insert("""
            INSERT INTO task
              (id, tenant_id, user_id, scene, title, status, input, result_summary, output_refs,
               progress, elapsed_ms, created_at, updated_at, finished_at)
            VALUES
              (#{id}, #{tenantId}, #{userId}, #{scene}, #{title}, #{status},
               CAST(#{input} AS jsonb), #{resultSummary}, CAST(#{outputRefs} AS jsonb),
               #{progress}, #{elapsedMs}, now(), now(), now())
            """)
    int insertTask(@Param("id") long id, @Param("tenantId") long tenantId, @Param("userId") long userId,
                   @Param("scene") String scene, @Param("title") String title,
                   @Param("status") String status, @Param("input") String input,
                   @Param("resultSummary") String resultSummary, @Param("outputRefs") String outputRefs,
                   @Param("progress") int progress, @Param("elapsedMs") long elapsedMs);
}
