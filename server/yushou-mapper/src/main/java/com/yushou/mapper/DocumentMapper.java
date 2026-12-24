package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Document;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：Document 表访问。 */
@Mapper
@Component("adminDocumentMapper")
public interface DocumentMapper extends BaseMapper<Document> {
}
