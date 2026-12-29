package com.yushou.mapper;

import com.yushou.model.entity.ConversationChannelBinding;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 外部通道会话绑定（V19）读写。并发首次绑定用 ON CONFLICT DO NOTHING + 回读，不抛唯一键异常。
 */
@Mapper
public interface ConversationChannelBindingMapper {

    @Insert("""
            INSERT INTO conversation_channel_binding
              (id, tenant_id, channel, user_id, external_chat_id, chat_type, conversation_id,
               last_inbound_at, created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{channel}, #{userId}, #{externalChatId}, #{chatType}, #{conversationId},
               now(), now(), now())
            ON CONFLICT (tenant_id, channel, user_id, external_chat_id) DO NOTHING
            """)
    int insertIfAbsent(@Param("id") long id, @Param("tenantId") long tenantId,
                       @Param("channel") String channel, @Param("userId") long userId,
                       @Param("externalChatId") String externalChatId, @Param("chatType") String chatType,
                       @Param("conversationId") long conversationId);

    @Select("""
            SELECT id, tenant_id, channel, user_id, external_chat_id, chat_type, conversation_id,
                   last_inbound_at, created_at, updated_at
            FROM conversation_channel_binding
            WHERE tenant_id = #{tenantId} AND channel = #{channel}
              AND user_id = #{userId} AND external_chat_id = #{externalChatId}
            """)
    ConversationChannelBinding selectByKey(@Param("tenantId") long tenantId, @Param("channel") String channel,
                                           @Param("userId") long userId,
                                           @Param("externalChatId") String externalChatId);

    @Select("""
            SELECT id, tenant_id, channel, user_id, external_chat_id, chat_type, conversation_id,
                   last_inbound_at, created_at, updated_at
            FROM conversation_channel_binding
            WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId}
            """)
    ConversationChannelBinding selectByConversation(@Param("tenantId") long tenantId,
                                                    @Param("conversationId") long conversationId);

    /** 懒修复：把绑定改指新建的会话（原会话已被用户删除） */
    @Update("""
            UPDATE conversation_channel_binding
               SET conversation_id = #{conversationId}, chat_type = #{chatType},
                   last_inbound_at = now(), updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int moveToConversation(@Param("id") long id, @Param("tenantId") long tenantId,
                           @Param("conversationId") long conversationId, @Param("chatType") String chatType);

    @Update("""
            UPDATE conversation_channel_binding
               SET last_inbound_at = now(), updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int touch(@Param("id") long id, @Param("tenantId") long tenantId);
}
