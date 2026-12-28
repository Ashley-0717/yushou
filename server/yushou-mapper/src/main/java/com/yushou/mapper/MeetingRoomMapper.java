package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.MeetingRoom;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 第十一章日程管理：meeting_room 表访问（会议位置字典）。
 */
@Mapper
public interface MeetingRoomMapper extends BaseMapper<MeetingRoom> {

    String COLUMNS = "id, tenant_id, name, status, created_at, updated_at";

    @Select("SELECT " + COLUMNS + " FROM meeting_room WHERE tenant_id = #{tenantId} AND status = 'ACTIVE' ORDER BY id")
    List<MeetingRoom> selectActiveByTenant(@Param("tenantId") long tenantId);

    @Select("SELECT " + COLUMNS + " FROM meeting_room WHERE tenant_id = #{tenantId} AND id = #{id} AND status = 'ACTIVE'")
    MeetingRoom selectActiveById(@Param("tenantId") long tenantId, @Param("id") long id);

    @Select("SELECT " + COLUMNS + " FROM meeting_room WHERE tenant_id = #{tenantId} AND name = #{name} AND status = 'ACTIVE' LIMIT 1")
    MeetingRoom selectActiveByName(@Param("tenantId") long tenantId, @Param("name") String name);

    @Select("SELECT " + COLUMNS + " FROM meeting_room WHERE tenant_id = #{tenantId} AND name = #{name} LIMIT 1")
    MeetingRoom selectByName(@Param("tenantId") long tenantId, @Param("name") String name);

    @Insert("""
            INSERT INTO meeting_room (id, tenant_id, name, status, created_at, updated_at)
            VALUES (#{id}, #{tenantId}, #{name}, #{status},
                    #{createdAt,jdbcType=TIMESTAMP}, #{updatedAt,jdbcType=TIMESTAMP})
            """)
    int insertRoom(MeetingRoom room);
}
