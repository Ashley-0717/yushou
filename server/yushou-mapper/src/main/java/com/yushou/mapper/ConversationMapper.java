package com.yushou.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.yushou.model.entity.Conversation;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 会话（conversation）读写。
 */
@Mapper
public interface ConversationMapper {

    @Insert("""
            INSERT INTO conversation
              (id, tenant_id, user_id, title, primary_scene, kb_ids, message_count, last_message_preview,
               version, created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{userId}, #{title}, #{primaryScene}, CAST(#{kbIds} AS jsonb), 0, '',
               0, now(), now())
            """)
    int insertConversation(@Param("id") long id, @Param("tenantId") long tenantId,
                           @Param("userId") long userId, @Param("title") String title,
                           @Param("primaryScene") String primaryScene, @Param("kbIds") String kbIds);

    @Select("""
            SELECT id, tenant_id, user_id, title, primary_scene, kb_ids::text AS kb_ids, message_count,
                   last_message_preview, last_message_at, version, created_at, updated_at, deleted_at
            FROM conversation
            WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    Conversation selectActive(@Param("id") long id, @Param("tenantId") long tenantId);

    @Select("""
            SELECT id, tenant_id, user_id, title, primary_scene, kb_ids::text AS kb_ids, message_count,
                   last_message_preview, last_message_at, version, created_at, updated_at, deleted_at
            FROM conversation
            WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    Conversation selectAny(@Param("id") long id, @Param("tenantId") long tenantId);

    @Select("""
            <script>
            SELECT id, tenant_id, user_id, title, primary_scene, kb_ids::text AS kb_ids, message_count,
                   last_message_preview, last_message_at, version, created_at, updated_at, deleted_at
            FROM conversation
            WHERE tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
              <if test="keyword != null and keyword != ''">
                AND title ILIKE CONCAT('%', #{keyword}, '%')
              </if>
            ORDER BY updated_at <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
              , id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Conversation> selectList(@Param("tenantId") long tenantId, @Param("userId") long userId,
                                  @Param("keyword") String keyword, @Param("sortOrder") String sortOrder,
                                  @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM conversation
            WHERE tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
              <if test="keyword != null and keyword != ''">
                AND title ILIKE CONCAT('%', #{keyword}, '%')
              </if>
            </script>
            """)
    long countList(@Param("tenantId") long tenantId, @Param("userId") long userId,
                   @Param("keyword") String keyword);

    /** 发送消息后更新会话统计（消息数 +2：用户消息 + 助手消息）；kbIds 非空时同步更新会话级知识库范围 */
    @Update("""
            <script>
            UPDATE conversation
               SET message_count = message_count + 2,
                   last_message_preview = #{preview},
                   last_message_at = now(),
                   primary_scene = #{scene},
                   <if test="kbIds != null">kb_ids = CAST(#{kbIds} AS jsonb),</if>
                   version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            </script>
            """)
    int updateAfterMessage(@Param("id") long id, @Param("tenantId") long tenantId,
                           @Param("preview") String preview, @Param("scene") String scene,
                           @Param("kbIds") String kbIds);

    @Update("""
            UPDATE conversation
               SET deleted_at = now(), updated_at = now(), version = version + 1
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 重新回答后刷新会话预览/场景与时间（不新增消息数，message_count 保持不变） */
    @Update("""
            UPDATE conversation
               SET last_message_preview = #{preview}, primary_scene = #{scene},
                   last_message_at = now(), version = version + 1, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int touchAfterRegenerate(@Param("id") long id, @Param("tenantId") long tenantId,
                             @Param("preview") String preview, @Param("scene") String scene);
}
