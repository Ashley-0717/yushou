package com.yushou.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.yushou.model.entity.TaskStep;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 任务步骤（task_step）。
 */
@Mapper
public interface TaskStepMapper {

    @Insert("""
            INSERT INTO task_step
              (id, tenant_id, task_id, step_code, step_name, seq, status, agent_code,
               tool_names, input_summary, output_summary, error_code, error_message,
               created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{taskId}, #{stepCode}, #{stepName}, #{seq}, 'PENDING', #{agentCode},
               '[]'::jsonb, #{inputSummary}, '', '', '', now(), now())
            """)
    int insertStep(@Param("id") long id, @Param("tenantId") long tenantId, @Param("taskId") long taskId,
                   @Param("stepCode") String stepCode, @Param("stepName") String stepName,
                   @Param("seq") int seq, @Param("agentCode") String agentCode,
                   @Param("inputSummary") String inputSummary);

    @Select("SELECT * FROM task_step WHERE id = #{id} AND tenant_id = #{tenantId}")
    TaskStep selectById(@Param("id") long id, @Param("tenantId") long tenantId);

    @Select("SELECT * FROM task_step WHERE task_id = #{taskId} AND tenant_id = #{tenantId} ORDER BY seq, id")
    List<TaskStep> selectByTask(@Param("taskId") long taskId, @Param("tenantId") long tenantId);

    @Update("""
            UPDATE task_step
               SET status = 'RUNNING', started_at = now(), updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int startStep(@Param("id") long id, @Param("tenantId") long tenantId);

    @Update("""
            UPDATE task_step
               SET status = #{status},
                   output_summary = #{outputSummary},
                   error_code = #{errorCode},
                   error_message = #{errorMessage},
                   finished_at = now(),
                   elapsed_ms = GREATEST(0, CAST(EXTRACT(EPOCH FROM (now() - COALESCE(started_at, created_at))) * 1000 AS BIGINT)),
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int finishStep(@Param("id") long id, @Param("tenantId") long tenantId,
                   @Param("status") String status, @Param("outputSummary") String outputSummary,
                   @Param("errorCode") String errorCode, @Param("errorMessage") String errorMessage);

    /** 任务取消时把尚未结束的步骤置为 CANCELLED */
    @Update("""
            UPDATE task_step
               SET status = 'CANCELLED',
                   finished_at = now(),
                   elapsed_ms = GREATEST(0, CAST(EXTRACT(EPOCH FROM (now() - COALESCE(started_at, created_at))) * 1000 AS BIGINT)),
                   updated_at = now()
             WHERE task_id = #{taskId} AND tenant_id = #{tenantId}
               AND status IN ('PENDING', 'RUNNING', 'WAITING_CONFIRM')
            """)
    int cancelOpenSteps(@Param("taskId") long taskId, @Param("tenantId") long tenantId);

    /** 任务失败时把尚未开始的步骤置为 SKIPPED */
    @Update("""
            UPDATE task_step
               SET status = 'SKIPPED', finished_at = now(), updated_at = now()
             WHERE task_id = #{taskId} AND tenant_id = #{tenantId} AND status = 'PENDING'
            """)
    int skipPendingSteps(@Param("taskId") long taskId, @Param("tenantId") long tenantId);

    @Select("""
            SELECT * FROM task_step
            WHERE tenant_id = #{tenantId} AND confirmation_id = #{confirmationId}
            ORDER BY seq
            LIMIT 1
            """)
    TaskStep selectByConfirmation(@Param("tenantId") long tenantId,
                                        @Param("confirmationId") long confirmationId);

    /** 确认单执行成功：关联等待步骤置为 SUCCEEDED */
    @Update("""
            UPDATE task_step
               SET status = 'SUCCEEDED',
                   output_summary = #{outputSummary},
                   error_code = '',
                   error_message = '',
                   finished_at = now(),
                   elapsed_ms = GREATEST(0, CAST(EXTRACT(EPOCH FROM (now() - COALESCE(started_at, created_at))) * 1000 AS BIGINT)),
                   updated_at = now()
             WHERE tenant_id = #{tenantId} AND confirmation_id = #{confirmationId}
               AND status IN ('WAITING_CONFIRM', 'RUNNING', 'PENDING')
            """)
    int finishByConfirmationSuccess(@Param("tenantId") long tenantId,
                                    @Param("confirmationId") long confirmationId,
                                    @Param("outputSummary") String outputSummary);

    /** 确认单被拒绝/过期/执行失败：关联等待步骤置为 FAILED */
    @Update("""
            UPDATE task_step
               SET status = 'FAILED',
                   error_code = #{errorCode},
                   error_message = #{errorMessage},
                   finished_at = now(),
                   elapsed_ms = GREATEST(0, CAST(EXTRACT(EPOCH FROM (now() - COALESCE(started_at, created_at))) * 1000 AS BIGINT)),
                   updated_at = now()
             WHERE tenant_id = #{tenantId} AND confirmation_id = #{confirmationId}
               AND status IN ('WAITING_CONFIRM', 'RUNNING', 'PENDING')
            """)
    int failByConfirmation(@Param("tenantId") long tenantId,
                           @Param("confirmationId") long confirmationId,
                           @Param("errorCode") String errorCode,
                           @Param("errorMessage") String errorMessage);

    @Select("SELECT COALESCE(MAX(seq), 0) FROM task_step WHERE task_id = #{taskId} AND tenant_id = #{tenantId}")
    int maxSeq(@Param("taskId") long taskId, @Param("tenantId") long tenantId);

    /** 步骤进入等待确认：记录状态与关联确认单 */
    @Update("""
            UPDATE task_step
               SET status = 'WAITING_CONFIRM',
                   confirmation_id = #{confirmationId},
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'RUNNING'
            """)
    int markWaitingConfirm(@Param("id") long id, @Param("tenantId") long tenantId,
                           @Param("confirmationId") long confirmationId);

    /** 任务被暂停/取消/接管时，把仍在执行的步骤标记为跳过并记录原因 */
    @Update("""
            UPDATE task_step
               SET status = 'SKIPPED',
                   output_summary = #{outputSummary},
                   error_code = '',
                   error_message = #{errorMessage},
                   finished_at = now(),
                   elapsed_ms = GREATEST(0, CAST(EXTRACT(EPOCH FROM (now() - COALESCE(started_at, created_at))) * 1000 AS BIGINT)),
                   updated_at = now()
             WHERE task_id = #{taskId} AND tenant_id = #{tenantId} AND status = 'RUNNING'
            """)
    int skipRunningSteps(@Param("taskId") long taskId, @Param("tenantId") long tenantId,
                         @Param("outputSummary") String outputSummary, @Param("errorMessage") String errorMessage);
}
