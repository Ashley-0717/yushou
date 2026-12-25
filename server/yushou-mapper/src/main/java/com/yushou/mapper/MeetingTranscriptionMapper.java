package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.MeetingTranscription;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 第十章会议纪要：meeting_transcription 表访问（10.4 发起转写 / 10.5 查询 / 10.6 校正发言人）。
 *
 * <p>speakers / hot_words / failed_reason 为 jsonb 列，写入统一 CAST 为 jsonb。</p>
 */
@Mapper
public interface MeetingTranscriptionMapper extends BaseMapper<MeetingTranscription> {

    /** 会议当前（最新一次）转写记录；重新发起后以最新一条为准，旧记录保留归档。 */
    @Select("""
            SELECT * FROM meeting_transcription
            WHERE tenant_id = #{tenantId} AND meeting_id = #{meetingId}
            ORDER BY created_at DESC, id DESC
            LIMIT 1
            """)
    MeetingTranscription selectLatest(@Param("tenantId") long tenantId, @Param("meetingId") long meetingId);

    /** 同一会议是否已有进行中（PENDING/PROCESSING）的转写，用于 10.4 重复发起 A0430 判断。 */
    @Select("""
            SELECT * FROM meeting_transcription
            WHERE tenant_id = #{tenantId} AND meeting_id = #{meetingId}
              AND status IN ('PENDING', 'PROCESSING')
            ORDER BY created_at DESC, id DESC
            LIMIT 1
            """)
    MeetingTranscription selectInProgress(@Param("tenantId") long tenantId, @Param("meetingId") long meetingId);

    @Insert("""
            INSERT INTO meeting_transcription
              (id, tenant_id, meeting_id, source, file_id, minutes_token, language, hot_words, status,
               progress, duration_ms, speakers, failed_reason, task_id, created_by, created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{meetingId}, #{source}, #{fileId,jdbcType=BIGINT}, #{minutesToken},
               #{language}, CAST(#{hotWords} AS jsonb), 'PENDING', 0, 0, '[]'::jsonb, '{}'::jsonb,
               #{taskId,jdbcType=BIGINT}, #{createdBy}, now(), now())
            """)
    int insertTranscription(MeetingTranscription transcription);

    /** 10.6 整体改名后回写 speakers JSONB。 */
    @Update("""
            UPDATE meeting_transcription
               SET speakers = CAST(#{speakers} AS jsonb), updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int updateSpeakers(@Param("id") long id, @Param("tenantId") long tenantId, @Param("speakers") String speakers);

    /** 10.4 异步执行：进入转写中。 */
    @Update("""
            UPDATE meeting_transcription
               SET status = 'PROCESSING', progress = #{progress}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int markProcessing(@Param("id") long id, @Param("tenantId") long tenantId, @Param("progress") int progress);

    /** 10.4 异步执行成功：回写语言、时长、说话人并置 COMPLETED。 */
    @Update("""
            UPDATE meeting_transcription
               SET status = 'COMPLETED',
                   progress = 100,
                   language = #{language},
                   duration_ms = #{durationMs},
                   speakers = CAST(#{speakers} AS jsonb),
                   failed_reason = '{}'::jsonb,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int markCompleted(@Param("id") long id, @Param("tenantId") long tenantId,
                      @Param("language") String language, @Param("durationMs") long durationMs,
                      @Param("speakers") String speakers);

    /** 10.4 异步执行失败：置 FAILED 并写入 failedReason。 */
    @Update("""
            UPDATE meeting_transcription
               SET status = 'FAILED',
                   failed_reason = CAST(#{failedReason} AS jsonb),
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int markFailed(@Param("id") long id, @Param("tenantId") long tenantId,
                   @Param("failedReason") String failedReason);
}
