package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Confirmation;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：Confirmation 表访问。 */
@Mapper
@Component("adminConfirmationMapper")
public interface ConfirmationMapper extends BaseMapper<Confirmation> {
}
