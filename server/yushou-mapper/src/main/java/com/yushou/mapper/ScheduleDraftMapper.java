package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.ScheduleDraft;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 第十一章日程管理：schedule_draft 表访问（11.1 创建草稿 / 11.2 修改重检 / 11.3 提交创建）。
 *
 * <p>实体中 reminder_minutes / conflicts / alternatives 未配置 jsonb TypeHandler，
 * 因此统一用显式 SQL：读取时 ::text 转 JSON 字符串，写入时 CAST(... AS jsonb)。</p>
 */
@Mapper
public interface ScheduleDraftMapper extends BaseMapper<ScheduleDraft> {

    String COLUMNS = """
            id, tenant_id, user_id, source, raw_text, time_zone, title, priority, description, start_time, end_time,
            location, room_id, room_name,
            attendees::text AS attendees, reminder_minutes::text AS reminder_minutes,
            conflicts::text AS conflicts, alternatives::text AS alternatives,
            missing_fields::text AS missing_fields,
            status, version, created_at, updated_at
            """;

    @Select("SELECT " + COLUMNS + " FROM schedule_draft WHERE tenant_id = #{tenantId} AND id = #{id}")
    ScheduleDraft selectActive(@Param("tenantId") long tenantId, @Param("id") long id);

    /**
     * 11.3 提交创建前锁定草稿行：串行化同一草稿的并发提交，
     * 配合“复用未结束的待确认单”避免不同幂等键同时各建一张 CALENDAR_CREATE。
     */
    @Select("SELECT id FROM schedule_draft WHERE tenant_id = #{tenantId} AND id = #{id} FOR UPDATE")
    Long lockActive(@Param("tenantId") long tenantId, @Param("id") long id);

    @Insert("""
            INSERT INTO schedule_draft
              (id, tenant_id, user_id, source, raw_text, time_zone, title, priority, description, start_time, end_time,
               location, room_id, room_name, attendees, reminder_minutes, conflicts, alternatives,
               missing_fields, status, version, created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{userId}, #{source}, #{rawText}, #{timeZone}, #{title},
               #{priority}, #{description},
               #{startTime,jdbcType=TIMESTAMP}, #{endTime,jdbcType=TIMESTAMP},
               #{location}, #{roomId}, #{roomName},
               CAST(#{attendees} AS jsonb), CAST(#{reminderMinutes} AS jsonb),
               CAST(#{conflicts} AS jsonb), CAST(#{alternatives} AS jsonb),
               CAST(#{missingFields} AS jsonb),
               #{status}, #{version}, #{createdAt,jdbcType=TIMESTAMP}, #{updatedAt,jdbcType=TIMESTAMP})
            """)
    int insertDraft(ScheduleDraft draft);

    /**
     * 11.2 修改草稿：乐观锁更新（version 匹配才更新并 version+1），返回 0 表示版本冲突 A0430。
     */
    @Update("""
            UPDATE schedule_draft
               SET source = #{d.source},
                   raw_text = #{d.rawText},
                   time_zone = #{d.timeZone},
                   title = #{d.title},
                   priority = #{d.priority},
                   description = #{d.description},
                   start_time = #{d.startTime,jdbcType=TIMESTAMP},
                   end_time = #{d.endTime,jdbcType=TIMESTAMP},
                   location = #{d.location},
                   room_id = #{d.roomId},
                   room_name = #{d.roomName},
                   attendees = CAST(#{d.attendees} AS jsonb),
                   reminder_minutes = CAST(#{d.reminderMinutes} AS jsonb),
                   conflicts = CAST(#{d.conflicts} AS jsonb),
                   alternatives = CAST(#{d.alternatives} AS jsonb),
                   missing_fields = CAST(#{d.missingFields} AS jsonb),
                   status = #{d.status},
                   version = version + 1,
                   updated_at = #{d.updatedAt,jdbcType=TIMESTAMP}
             WHERE id = #{d.id} AND tenant_id = #{d.tenantId} AND user_id = #{d.userId}
               AND version = #{expectedVersion}
            """)
    int updateWithVersion(@Param("d") ScheduleDraft draft, @Param("expectedVersion") int expectedVersion);
}
