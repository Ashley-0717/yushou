package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Prompt;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：Prompt 表访问。 */
@Mapper
@Component("adminPromptMapper")
public interface PromptMapper extends BaseMapper<Prompt> {
}
