package com.yushou.api.conversation.mapper;

import com.yushou.model.entity.MessageFeedback;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 回答反馈（message_feedback）。
 */
public interface MessageFeedbackMapper {

    @Insert("""
            INSERT INTO message_feedback
              (id, tenant_id, conversation_id, message_id, user_id, feedback_type, reason_code,
               content, expected_answer, created_at)
            VALUES
              (#{id}, #{tenantId}, #{conversationId}, #{messageId}, #{userId}, #{feedbackType},
               #{reasonCode}, #{content}, #{expectedAnswer}, now())
            """)
    int insertFeedback(@Param("id") long id, @Param("tenantId") long tenantId,
                       @Param("conversationId") long conversationId, @Param("messageId") long messageId,
                       @Param("userId") long userId, @Param("feedbackType") String feedbackType,
                       @Param("reasonCode") String reasonCode, @Param("content") String content,
                       @Param("expectedAnswer") String expectedAnswer);

    @Select("SELECT * FROM message_feedback WHERE id = #{id} AND tenant_id = #{tenantId}")
    MessageFeedback selectById(@Param("id") long id, @Param("tenantId") long tenantId);

    @Select("""
            <script>
            SELECT * FROM message_feedback
            WHERE tenant_id = #{tenantId}
              AND id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<MessageFeedback> selectByIds(@Param("tenantId") long tenantId, @Param("ids") List<Long> ids);
}
