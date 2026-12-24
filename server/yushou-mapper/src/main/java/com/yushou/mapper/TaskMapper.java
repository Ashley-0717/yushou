package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Task;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：Task 表访问。 */
@Mapper
@Component("adminTaskMapper")
public interface TaskMapper extends BaseMapper<Task> {
}
