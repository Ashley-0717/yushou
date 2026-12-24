package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.EvalItem;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：EvalItem 表访问。 */
@Mapper
@Component("adminEvalItemMapper")
public interface EvalItemMapper extends BaseMapper<EvalItem> {
}
