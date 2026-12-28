package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.MeetingMinute;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;

/**
 * 第十章会议纪要：meeting_minute 表访问（10.7 生成 / 10.8 查询 / 10.9 编辑）。
 *
 * <p>实体中 resolutions / action_items 未配置 jsonb TypeHandler，因此这里统一用显式 SQL：
 * 读取时 ::text 转 JSON 字符串，写入时 CAST(... AS jsonb)。</p>
 */
@Mapper
public interface MeetingMinuteMapper extends BaseMapper<MeetingMinute> {

    String COLUMNS = """
            id, tenant_id, meeting_id, status, version, progress, template_id, summary,
            key_points::text AS key_points, resolutions::text AS resolutions, action_items::text AS action_items,
            confirmed_by, confirmed_by_name, confirmed_at, last_generated_at, created_at, updated_at
            """;

    @Select("SELECT " + COLUMNS + " FROM meeting_minute WHERE tenant_id = #{tenantId} AND meeting_id = #{meetingId}")
    MeetingMinute selectByMeeting(@Param("tenantId") long tenantId, @Param("meetingId") long meetingId);

    @Select("SELECT " + COLUMNS + " FROM meeting_minute WHERE tenant_id = #{tenantId} AND id = #{id}")
    MeetingMinute selectMinuteById(@Param("tenantId") long tenantId, @Param("id") long id);

    @Insert("""
            INSERT INTO meeting_minute
              (id, tenant_id, meeting_id, status, version, progress, template_id, summary, key_points,
               resolutions, action_items, confirmed_by_name, created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{meetingId}, #{status}, #{version}, COALESCE(#{progress,jdbcType=INTEGER}, 0),
               #{templateId,jdbcType=BIGINT}, #{summary},
               CAST(#{keyPoints} AS jsonb), CAST(#{resolutions} AS jsonb), CAST(#{actionItems} AS jsonb),
               '', now(), now())
            """)
    int insertMinute(MeetingMinute minute);

    /** 10.7 进入生成中：状态置 GENERATING（原内容保留，直到生成完成写入新版本）。 */
    @Update("""
            UPDATE meeting_minute
               SET status = 'GENERATING',
                   progress = 10,
                   template_id = COALESCE(#{templateId,jdbcType=BIGINT}, template_id),
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int markGenerating(@Param("id") long id, @Param("tenantId") long tenantId,
                       @Param("templateId") Long templateId);

    /** 10.7 生成中进度回写（仅 GENERATING 状态生效，避免覆盖人工编辑）。 */
    @Update("""
            UPDATE meeting_minute
               SET progress = #{progress}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'GENERATING'
            """)
    int markProgress(@Param("id") long id, @Param("tenantId") long tenantId,
                     @Param("progress") int progress);

    /**
     * 10.7 异步生成完成：写入结构化纪要并 version+1、状态回到 DRAFT（保留原确认信息清空）。
     * 返回 0 表示生成期间版本已变化（A0430）。
     */
    @Update("""
            UPDATE meeting_minute
               SET summary = #{summary},
                   key_points = CAST(#{keyPoints} AS jsonb),
                   resolutions = CAST(#{resolutions} AS jsonb),
                   action_items = CAST(#{actionItems} AS jsonb),
                   status = 'DRAFT',
                   progress = 100,
                   confirmed_by = NULL,
                   confirmed_by_name = '',
                   confirmed_at = NULL,
                   last_generated_at = now(),
                   version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND version = #{expectedVersion}
            """)
    int finishGeneration(@Param("id") long id,
                         @Param("tenantId") long tenantId,
                         @Param("summary") String summary,
                         @Param("keyPoints") String keyPoints,
                         @Param("resolutions") String resolutions,
                         @Param("actionItems") String actionItems,
                         @Param("expectedVersion") int expectedVersion);

    /** 10.7 异步生成失败：GENERATING 回退为 DRAFT，允许重新发起生成。 */
    @Update("""
            UPDATE meeting_minute
               SET status = 'DRAFT', progress = 0, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'GENERATING'
            """)
    int resetGenerating(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 10.11 确认执行成功：纪要置 CONFIRMED 并回写确认人/确认时间。 */
    @Update("""
            UPDATE meeting_minute
               SET status = 'CONFIRMED',
                   confirmed_by = #{confirmedBy},
                   confirmed_by_name = #{confirmedByName},
                   confirmed_at = #{confirmedAt,jdbcType=TIMESTAMP},
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int markConfirmed(@Param("id") long id, @Param("tenantId") long tenantId,
                      @Param("confirmedBy") Long confirmedBy,
                      @Param("confirmedByName") String confirmedByName,
                      @Param("confirmedAt") OffsetDateTime confirmedAt);

    /**
     * 10.9 编辑纪要：乐观锁更新（version 匹配才更新并把 version+1），返回 0 表示版本冲突 A0430。
     */
    @Update("""
            UPDATE meeting_minute
               SET summary = #{summary},
                   key_points = CAST(#{keyPoints} AS jsonb),
                   resolutions = CAST(#{resolutions} AS jsonb),
                   action_items = CAST(#{actionItems} AS jsonb),
                   status = #{status},
                   progress = 100,
                   confirmed_by = #{confirmedBy,jdbcType=BIGINT},
                   confirmed_by_name = #{confirmedByName},
                   confirmed_at = #{confirmedAt,jdbcType=TIMESTAMP},
                   version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND version = #{expectedVersion}
            """)
    int updateWithVersion(@Param("id") long id,
                          @Param("tenantId") long tenantId,
                          @Param("summary") String summary,
                          @Param("keyPoints") String keyPoints,
                          @Param("resolutions") String resolutions,
                          @Param("actionItems") String actionItems,
                          @Param("status") String status,
                          @Param("confirmedBy") Long confirmedBy,
                          @Param("confirmedByName") String confirmedByName,
                          @Param("confirmedAt") OffsetDateTime confirmedAt,
                          @Param("expectedVersion") int expectedVersion);

    @Delete("""
            DELETE FROM meeting_minute
            WHERE tenant_id = #{tenantId} AND meeting_id = #{meetingId}
            """)
    int deleteByMeeting(@Param("tenantId") long tenantId, @Param("meetingId") long meetingId);
}
