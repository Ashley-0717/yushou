package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.ModelRoute;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：ModelRoute 表访问。 */
@Mapper
@Component("adminModelRouteMapper")
public interface ModelRouteMapper extends BaseMapper<ModelRoute> {
}
