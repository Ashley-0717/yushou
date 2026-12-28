package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.mapper.condition.AttendeeLookupCondition;
import com.yushou.mapper.condition.DirectorySearchCondition;
import com.yushou.model.entity.AppUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Component;

import java.util.List;



/** 第十五章管理后台：AppUser 表访问。 */
@Mapper
@Component("adminAppUserMapper")
public interface AppUserMapper extends BaseMapper<AppUser> {

    /**
     * 部门（deptId 为空时整个租户）在职成员数，用于工作台主管/管理者视图 deptMetrics.memberCount。
     */
    @Select("""
            <script>
            SELECT COUNT(*) FROM app_user u
            WHERE u.tenant_id = #{tenantId}
              AND u.status = 'ACTIVE'
              AND u.deleted_at IS NULL
            <if test="deptId != null"> AND u.dept_id = #{deptId}</if>
            </script>
            """)
    long countActiveMembers(@Param("tenantId") long tenantId, @Param("deptId") Long deptId);

    /**
     * 5.8 更新当前用户资料（presence 语义：仅更新请求中出现的字段；session_version 不变）。
     */
    @Update("""
            <script>
            UPDATE app_user
            SET <if test="namePresent">name = #{name},</if>
                <if test="avatarPresent">avatar_url = #{avatarUrl},</if>
                updated_at = now()
            WHERE id = #{userId}
              AND tenant_id = #{tenantId}
              AND deleted_at IS NULL
            </script>
            """)
    int updateProfile(@Param("tenantId") long tenantId,
                      @Param("userId") long userId,
                      @Param("namePresent") boolean namePresent,
                      @Param("name") String name,
                      @Param("avatarPresent") boolean avatarPresent,
                      @Param("avatarUrl") String avatarUrl);

    /**
     * 5.7 更新个人偏好：JSONB 列显式 CAST，避免 JDBC 以 varchar 写入报类型错误。
     */
    @Update("""
            UPDATE app_user
            SET language = #{language},
                time_zone = #{timeZone},
                notification_channels = CAST(#{notificationChannels} AS jsonb),
                quiet_hours = CAST(#{quietHours} AS jsonb),
                default_template_ids = CAST(#{defaultTemplateIds} AS jsonb),
                updated_at = now()
            WHERE id = #{userId}
              AND tenant_id = #{tenantId}
              AND deleted_at IS NULL
            """)
    int updatePreferences(@Param("tenantId") long tenantId,
                          @Param("userId") long userId,
                          @Param("language") String language,
                          @Param("timeZone") String timeZone,
                          @Param("notificationChannels") String notificationChannels,
                          @Param("quietHours") String quietHours,
                          @Param("defaultTemplateIds") String defaultTemplateIds);

    /**
     * 登录成功回写最近登录时间。
     */
    @Update("""
            UPDATE app_user
            SET last_login_at = now(), updated_at = now()
            WHERE id = #{userId} AND tenant_id = #{tenantId}
            """)
    int touchLastLogin(@Param("tenantId") long tenantId, @Param("userId") long userId);

    /**
     * 6.4 通讯录事件 / 每日对账：变更用户状态（LEFT / DISABLED）并递增会话版本（≤15 分钟强制下线）。
     */
    @Update("""
            UPDATE app_user
            SET status = #{status},
                session_version = session_version + 1,
                updated_at = now()
            WHERE id = #{userId}
              AND tenant_id = #{tenantId}
              AND deleted_at IS NULL
            """)
    int updateStatusAndBumpSession(@Param("tenantId") long tenantId,
                                   @Param("userId") long userId,
                                   @Param("status") String status);

    /**
     * 6.4 通讯录事件：姓名变更时更新姓名并递增会话版本（下次请求刷新令牌信息）。
     */
    @Update("""
            UPDATE app_user
            SET name = #{name},
                session_version = session_version + 1,
                updated_at = now()
            WHERE id = #{userId}
              AND tenant_id = #{tenantId}
              AND deleted_at IS NULL
            """)
    int updateNameAndBumpSession(@Param("tenantId") long tenantId,
                                 @Param("userId") long userId,
                                 @Param("name") String name);

    /**
     * 11.1 自然语言参与人解析：同租户在职（ACTIVE）用户按小写化邮箱/姓名批量匹配。
     * 只回传最小字段，避免读取 jsonb 偏好列。
     */
    @Select("""
            <script>
            SELECT id, tenant_id, dept_id, name, email, status
            FROM app_user
            WHERE tenant_id = #{q.tenantId}
              AND deleted_at IS NULL
              AND status = 'ACTIVE'
              AND (
                <if test="q.emailsLower != null and q.emailsLower.size() > 0">
                  LOWER(email) IN
                  <foreach collection="q.emailsLower" item="e" open="(" separator="," close=")">#{e}</foreach>
                </if>
                <if test="q.emailsLower != null and q.emailsLower.size() > 0 and q.namesLower != null and q.namesLower.size() > 0">
                  OR
                </if>
                <if test="q.namesLower != null and q.namesLower.size() > 0">
                  LOWER(name) IN
                  <foreach collection="q.namesLower" item="n" open="(" separator="," close=")">#{n}</foreach>
                </if>
              )
            </script>
            """)
    List<AppUser> selectActiveByEmailOrName(@Param("q") AttendeeLookupCondition condition);

    /**
     * 参与人选择器：当前租户在职用户按姓名/邮箱模糊检索（keyword 已小写化并转义 LIKE 通配符）。
     */
    @Select("""
            SELECT id, tenant_id, dept_id, name, email, status
            FROM app_user
            WHERE tenant_id = #{q.tenantId}
              AND deleted_at IS NULL
              AND status = 'ACTIVE'
              AND (LOWER(name) LIKE CONCAT('%', #{q.keyword}, '%') ESCAPE '\\'
                   OR LOWER(email) LIKE CONCAT('%', #{q.keyword}, '%') ESCAPE '\\')
            ORDER BY name, id
            LIMIT #{q.limit}
            """)
    List<AppUser> searchActiveUsers(@Param("q") DirectorySearchCondition condition);
}
