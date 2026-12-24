package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.ToolRegistry;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：ToolRegistry 表访问。 */
@Mapper
@Component("adminToolRegistryMapper")
public interface ToolRegistryMapper extends BaseMapper<ToolRegistry> {
}
