package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.ScheduleReminderLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ScheduleReminderLogMapper extends BaseMapper<ScheduleReminderLog> {

    /** 插入提醒记录；唯一键冲突说明已提醒过，返回 0 不重复发通知。 */
    @Insert("""
            INSERT INTO schedule_reminder_log
              (id, tenant_id, schedule_id, user_id, minutes_before, remind_at, created_at)
            VALUES
              (#{r.id}, #{r.tenantId}, #{r.scheduleId}, #{r.userId}, #{r.minutesBefore},
               #{r.remindAt,jdbcType=TIMESTAMP}, #{r.createdAt,jdbcType=TIMESTAMP})
            ON CONFLICT (schedule_id, user_id, minutes_before, remind_at) DO NOTHING
            """)
    int insertIgnore(@Param("r") ScheduleReminderLog log);
}
