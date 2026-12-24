package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.ModelConfig;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：ModelConfig 表访问。 */
@Mapper
@Component("adminModelConfigMapper")
public interface ModelConfigMapper extends BaseMapper<ModelConfig> {
}
