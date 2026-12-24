package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Tenant;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：Tenant 表访问。 */
@Mapper
@Component("adminTenantMapper")
public interface TenantMapper extends BaseMapper<Tenant> {
}
