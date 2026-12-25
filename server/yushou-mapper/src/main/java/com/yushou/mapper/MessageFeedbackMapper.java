package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.MessageFeedback;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Component;



/** 第十五章管理后台：MessageFeedback 表访问。 */
@Mapper
@Component("adminMessageFeedbackMapper")
public interface MessageFeedbackMapper extends BaseMapper<MessageFeedback> {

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
    MessageFeedback selectFeedbackById(@Param("id") long id, @Param("tenantId") long tenantId);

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
