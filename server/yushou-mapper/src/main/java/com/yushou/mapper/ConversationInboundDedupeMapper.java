package com.yushou.mapper;

import com.yushou.model.entity.ConversationInboundDedupe;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 外部通道入站去重（V19）读写。同消息重推/并发：ON CONFLICT DO NOTHING 返回 0，再回读既有记录。
 */
@Mapper
public interface ConversationInboundDedupeMapper {

    @Insert("""
            INSERT INTO conversation_inbound_dedupe
              (id, tenant_id, channel, external_message_id, conversation_id, created_at)
            VALUES
              (#{id}, #{tenantId}, #{channel}, #{externalMessageId}, #{conversationId}, now())
            ON CONFLICT (tenant_id, channel, external_message_id) DO NOTHING
            """)
    int insertIfAbsent(@Param("id") long id, @Param("tenantId") long tenantId,
                       @Param("channel") String channel, @Param("externalMessageId") String externalMessageId,
                       @Param("conversationId") long conversationId);

    @Select("""
            SELECT id, tenant_id, channel, external_message_id, conversation_id, created_at
            FROM conversation_inbound_dedupe
            WHERE tenant_id = #{tenantId} AND channel = #{channel}
              AND external_message_id = #{externalMessageId}
            """)
    ConversationInboundDedupe selectByKey(@Param("tenantId") long tenantId, @Param("channel") String channel,
                                          @Param("externalMessageId") String externalMessageId);
}
