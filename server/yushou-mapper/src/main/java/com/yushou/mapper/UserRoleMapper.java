package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.UserRole;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：UserRole 表访问。 */
@Mapper
@Component("adminUserRoleMapper")
public interface UserRoleMapper extends BaseMapper<UserRole> {
}
