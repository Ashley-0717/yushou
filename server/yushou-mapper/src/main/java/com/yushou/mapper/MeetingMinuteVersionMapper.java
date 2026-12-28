package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.MeetingMinuteVersion;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 第十章会议纪要：meeting_minute_version 表访问（10.10 纪要版本记录）。
 */
@Mapper
public interface MeetingMinuteVersionMapper extends BaseMapper<MeetingMinuteVersion> {

    String COLUMNS = """
            id, tenant_id, minute_id, meeting_id, version, summary,
            key_points::text AS key_points, resolutions::text AS resolutions, action_items::text AS action_items,
            change_type, created_by, created_by_name, created_at
            """;

    @Insert("""
            INSERT INTO meeting_minute_version
              (id, tenant_id, minute_id, meeting_id, version, summary, key_points, resolutions,
               action_items, change_type, created_by, created_by_name, created_at)
            VALUES
              (#{id}, #{tenantId}, #{minuteId}, #{meetingId}, #{version}, #{summary},
               CAST(#{keyPoints} AS jsonb), CAST(#{resolutions} AS jsonb), CAST(#{actionItems} AS jsonb),
               #{changeType}, #{createdBy}, #{createdByName}, now())
            """)
    int insertVersion(MeetingMinuteVersion version);

    @Select("""
            <script>
            SELECT
            """ + COLUMNS + """
            FROM meeting_minute_version
            WHERE tenant_id = #{tenantId} AND meeting_id = #{meetingId}
            ORDER BY version <choose><when test="asc">ASC</when><otherwise>DESC</otherwise></choose>, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<MeetingMinuteVersion> selectPage(@Param("tenantId") long tenantId,
                                          @Param("meetingId") long meetingId,
                                          @Param("asc") boolean asc,
                                          @Param("limit") int limit,
                                          @Param("offset") long offset);

    @Select("""
            SELECT COUNT(*) FROM meeting_minute_version
            WHERE tenant_id = #{tenantId} AND meeting_id = #{meetingId}
            """)
    long countByMeeting(@Param("tenantId") long tenantId, @Param("meetingId") long meetingId);

    @Delete("""
            DELETE FROM meeting_minute_version
            WHERE tenant_id = #{tenantId} AND meeting_id = #{meetingId}
            """)
    int deleteByMeeting(@Param("tenantId") long tenantId, @Param("meetingId") long meetingId);
}
