package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Role;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：Role 表访问。 */
@Mapper
@Component("adminRoleMapper")
public interface RoleMapper extends BaseMapper<Role> {
}
