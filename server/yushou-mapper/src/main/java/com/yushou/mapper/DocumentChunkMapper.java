package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.DocumentChunk;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

/** 第十五章管理后台：DocumentChunk 表访问。 */
@Mapper
@Component("adminDocumentChunkMapper")
public interface DocumentChunkMapper extends BaseMapper<DocumentChunk> {
}
