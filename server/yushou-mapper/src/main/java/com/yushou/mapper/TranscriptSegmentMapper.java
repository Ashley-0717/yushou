package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.TranscriptSegment;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 第十章会议纪要：transcript_segment 表访问（10.5 转写结果片段 / 10.6 片段说话人纠正）。
 */
@Mapper
public interface TranscriptSegmentMapper extends BaseMapper<TranscriptSegment> {

    @Select("""
            SELECT * FROM transcript_segment
            WHERE tenant_id = #{tenantId} AND transcription_id = #{transcriptionId}
            ORDER BY seq ASC, id ASC
            """)
    List<TranscriptSegment> selectByTranscription(@Param("tenantId") long tenantId,
                                                  @Param("transcriptionId") long transcriptionId);

    @Select("""
            SELECT * FROM transcript_segment
            WHERE tenant_id = #{tenantId} AND transcription_id = #{transcriptionId} AND id = #{id}
            """)
    TranscriptSegment selectInTranscription(@Param("tenantId") long tenantId,
                                            @Param("transcriptionId") long transcriptionId,
                                            @Param("id") long id);

    /** 10.4 异步执行成功：写入转写片段。 */
    @Insert("""
            INSERT INTO transcript_segment
              (id, tenant_id, transcription_id, seq, start_ms, end_ms, speaker_id, speaker_name,
               text, confidence, created_at, updated_at)
            VALUES
              (#{s.id}, #{s.tenantId}, #{s.transcriptionId}, #{s.seq}, #{s.startMs}, #{s.endMs},
               #{s.speakerId}, #{s.speakerName}, #{s.text}, #{s.confidence}, now(), now())
            """)
    int insertSegment(@Param("s") TranscriptSegment segment);

    /** 10.6 按说话人整体改名：返回实际发生变化的片段数。 */
    @Update("""
            UPDATE transcript_segment
               SET speaker_name = #{speakerName}, updated_at = now()
             WHERE tenant_id = #{tenantId} AND transcription_id = #{transcriptionId}
               AND speaker_id = #{speakerId} AND speaker_name <> #{speakerName}
            """)
    int updateSpeakerNameBySpeakerId(@Param("tenantId") long tenantId,
                                     @Param("transcriptionId") long transcriptionId,
                                     @Param("speakerId") String speakerId,
                                     @Param("speakerName") String speakerName);

    /** 10.6 对个别片段纠正说话人：返回 1 表示发生了变化。 */
    @Update("""
            UPDATE transcript_segment
               SET speaker_name = #{speakerName}, updated_at = now()
             WHERE tenant_id = #{tenantId} AND transcription_id = #{transcriptionId}
               AND id = #{segmentId} AND speaker_name <> #{speakerName}
            """)
    int updateSpeakerNameBySegmentId(@Param("tenantId") long tenantId,
                                     @Param("transcriptionId") long transcriptionId,
                                     @Param("segmentId") long segmentId,
                                     @Param("speakerName") String speakerName);
}
