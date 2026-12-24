package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.OrganizationSyncJob;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：OrganizationSyncJob 表访问。 */
@Mapper
@Component("adminOrganizationSyncJobMapper")
public interface OrganizationSyncJobMapper extends BaseMapper<OrganizationSyncJob> {
}
