package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.ModelCallLog;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：ModelCallLog 表访问。 */
@Mapper
@Component("adminModelCallLogMapper")
public interface ModelCallLogMapper extends BaseMapper<ModelCallLog> {
}
