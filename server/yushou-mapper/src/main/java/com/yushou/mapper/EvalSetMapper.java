package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.EvalSet;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：EvalSet 表访问。 */
@Mapper
@Component("adminEvalSetMapper")
public interface EvalSetMapper extends BaseMapper<EvalSet> {
}
