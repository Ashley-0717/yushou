package com.yushou.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.yushou.model.entity.ConversationMessage;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 会话消息（conversation_message）：JSONB 字段统一用 ::text 读取、CAST 写入。
 */
@Mapper
public interface ConversationMessageMapper {

    String COLUMNS = "id, tenant_id, conversation_id, user_id, role, status, content, task_id, "
            + "citations::text AS citations, attachments::text AS attachments, feedback_id, "
            + "finish_reason, error::text AS error, elapsed_ms, model_name, prompt_tokens, completion_tokens, "
            + "created_at, updated_at";

    @Insert("""
            INSERT INTO conversation_message
              (id, tenant_id, conversation_id, user_id, role, status, content, task_id,
               citations, attachments, feedback_id, finish_reason, error, elapsed_ms, model_name,
               created_at, updated_at)
            VALUES
              (#{m.id}, #{m.tenantId}, #{m.conversationId}, #{m.userId}, #{m.role}, #{m.status}, #{m.content},
               #{m.taskId}, CAST(#{m.citations} AS jsonb), CAST(#{m.attachments} AS jsonb), NULL,
               #{m.finishReason}, CAST(#{m.error} AS jsonb), #{m.elapsedMs}, #{m.modelName}, now(), now())
            """)
    int insertMessage(@Param("m") ConversationMessage message);

    @Select("SELECT " + COLUMNS + " FROM conversation_message WHERE id = #{id} AND tenant_id = #{tenantId}")
    ConversationMessage selectById(@Param("id") long id, @Param("tenantId") long tenantId);

    @Select("""
            <script>
            SELECT id, tenant_id, conversation_id, user_id, role, status, content, task_id,
                   citations::text AS citations, attachments::text AS attachments, feedback_id,
                   finish_reason, error::text AS error, elapsed_ms, model_name, prompt_tokens, completion_tokens,
                   created_at, updated_at
            FROM conversation_message
            WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId}
            ORDER BY created_at <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
              , id <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<ConversationMessage> selectList(@Param("tenantId") long tenantId,
                                         @Param("conversationId") long conversationId,
                                         @Param("sortOrder") String sortOrder,
                                         @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM conversation_message WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId}")
    long countByConversation(@Param("tenantId") long tenantId, @Param("conversationId") long conversationId);

    /** 会话内最近若干条用户消息内容（按时间倒序，供追问时结合上一轮问题检索） */
    @Select("""
            SELECT content
            FROM conversation_message
            WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId}
              AND role = 'USER' AND status = 'COMPLETED'
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit}
            """)
    List<String> selectRecentUserContents(@Param("tenantId") long tenantId,
                                          @Param("conversationId") long conversationId,
                                          @Param("limit") int limit);

    /** 流式生成中：增量更新已生成内容 */
    @Update("""
            UPDATE conversation_message
               SET content = #{content}, elapsed_ms = #{elapsedMs}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'GENERATING'
            """)
    int updateGeneratingContent(@Param("id") long id, @Param("tenantId") long tenantId,
                                @Param("content") String content, @Param("elapsedMs") long elapsedMs);

    @Update("""
            UPDATE conversation_message
               SET status = 'COMPLETED', content = #{content}, citations = CAST(#{citations} AS jsonb),
                   finish_reason = #{finishReason}, error = '{}'::jsonb, elapsed_ms = #{elapsedMs},
                   model_name = #{modelName}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int completeMessage(@Param("id") long id, @Param("tenantId") long tenantId,
                        @Param("content") String content, @Param("citations") String citations,
                        @Param("finishReason") String finishReason, @Param("elapsedMs") long elapsedMs,
                        @Param("modelName") String modelName);

    /** 用户停止生成：保留已输出内容，消息置 FAILED 且 finish_reason=CANCELLED */
    @Update("""
            UPDATE conversation_message
               SET status = 'FAILED', content = #{content}, error = CAST(#{error} AS jsonb),
                   finish_reason = 'CANCELLED', elapsed_ms = #{elapsedMs}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'GENERATING'
            """)
    int cancelMessage(@Param("id") long id, @Param("tenantId") long tenantId,
                      @Param("content") String content, @Param("error") String error,
                      @Param("elapsedMs") long elapsedMs);

    @Update("""
            UPDATE conversation_message
               SET status = 'FAILED', error = CAST(#{error} AS jsonb), finish_reason = 'ERROR',
                   elapsed_ms = #{elapsedMs}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int failMessage(@Param("id") long id, @Param("tenantId") long tenantId,
                    @Param("error") String error, @Param("elapsedMs") long elapsedMs);

    @Update("""
            UPDATE conversation_message
               SET feedback_id = #{feedbackId}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int updateFeedback(@Param("id") long id, @Param("tenantId") long tenantId,
                       @Param("feedbackId") long feedbackId);

    /** 会话最后一条消息（用于校验「重新回答」只能针对最后一个回答） */
    @Select("SELECT " + COLUMNS + " FROM conversation_message"
            + " WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId}"
            + " ORDER BY created_at DESC, id DESC LIMIT 1")
    ConversationMessage selectLastMessage(@Param("tenantId") long tenantId,
                                          @Param("conversationId") long conversationId);

    /** 某条助手消息之前最近一条用户消息（重新回答时复用该提问） */
    @Select("SELECT " + COLUMNS + " FROM conversation_message"
            + " WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId} AND role = 'USER'"
            + " AND (created_at, id) < (SELECT created_at, id FROM conversation_message"
            + " WHERE id = #{assistantMessageId} AND tenant_id = #{tenantId})"
            + " ORDER BY created_at DESC, id DESC LIMIT 1")
    ConversationMessage selectPreviousUserMessage(@Param("tenantId") long tenantId,
                                                  @Param("conversationId") long conversationId,
                                                  @Param("assistantMessageId") long assistantMessageId);

    /** 重新回答时当前提问之前最近一条用户消息内容（追问上文，排除当前这一轮提问） */
    @Select("SELECT content FROM conversation_message"
            + " WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId}"
            + " AND role = 'USER' AND status = 'COMPLETED'"
            + " AND (created_at, id) < (SELECT created_at, id FROM conversation_message"
            + " WHERE id = #{beforeMessageId} AND tenant_id = #{tenantId})"
            + " ORDER BY created_at DESC, id DESC LIMIT 1")
    String selectPreviousUserContent(@Param("tenantId") long tenantId,
                                     @Param("conversationId") long conversationId,
                                     @Param("beforeMessageId") long beforeMessageId);

    /** 重新回答：重置助手消息为 GENERATING 并绑定新任务（生成中的消息不可重置） */
    @Update("""
            UPDATE conversation_message
               SET status = 'GENERATING', content = '', citations = CAST('[]' AS jsonb),
                   error = CAST('{}' AS jsonb), finish_reason = '', elapsed_ms = 0, model_name = '',
                   task_id = #{taskId}, feedback_id = NULL, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND status <> 'GENERATING'
            """)
    int resetAssistantForRegenerate(@Param("id") long id, @Param("tenantId") long tenantId,
                                    @Param("taskId") long taskId);

    /** 重新回答：用户消息与新任务共享 taskId */
    @Update("""
            UPDATE conversation_message
               SET task_id = #{taskId}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int updateTaskId(@Param("id") long id, @Param("tenantId") long tenantId,
                     @Param("taskId") long taskId);
}
