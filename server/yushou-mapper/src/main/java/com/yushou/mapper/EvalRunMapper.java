package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.EvalRun;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：EvalRun 表访问。 */
@Mapper
@Component("adminEvalRunMapper")
public interface EvalRunMapper extends BaseMapper<EvalRun> {
}
