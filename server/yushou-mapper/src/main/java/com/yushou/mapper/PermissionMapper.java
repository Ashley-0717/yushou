package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Permission;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：Permission 表访问。 */
@Mapper
@Component("adminPermissionMapper")
public interface PermissionMapper extends BaseMapper<Permission> {
}
