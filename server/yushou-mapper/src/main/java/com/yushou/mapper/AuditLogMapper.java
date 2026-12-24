package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.AuditLog;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：AuditLog 表访问。 */
@Mapper
@Component("adminAuditLogMapper")
public interface AuditLogMapper extends BaseMapper<AuditLog> {
}
