package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.KnowledgeBase;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：KnowledgeBase 表访问。 */
@Mapper
@Component("adminKnowledgeBaseMapper")
public interface KnowledgeBaseMapper extends BaseMapper<KnowledgeBase> {
}
