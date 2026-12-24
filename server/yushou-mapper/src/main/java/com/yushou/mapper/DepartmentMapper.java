package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Department;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：Department 表访问。 */
@Mapper
@Component("adminDepartmentMapper")
public interface DepartmentMapper extends BaseMapper<Department> {
}
