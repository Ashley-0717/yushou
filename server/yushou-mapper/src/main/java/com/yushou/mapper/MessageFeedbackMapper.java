package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.MessageFeedback;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：MessageFeedback 表访问。 */
@Mapper
@Component("adminMessageFeedbackMapper")
public interface MessageFeedbackMapper extends BaseMapper<MessageFeedback> {
}
