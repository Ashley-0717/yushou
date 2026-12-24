package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.PromptVersion;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：PromptVersion 表访问。 */
@Mapper
@Component("adminPromptVersionMapper")
public interface PromptVersionMapper extends BaseMapper<PromptVersion> {
}
