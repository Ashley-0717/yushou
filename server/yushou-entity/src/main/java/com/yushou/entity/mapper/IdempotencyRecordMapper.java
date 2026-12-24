package com.yushou.entity.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.entity.entity.IdempotencyRecord;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IdempotencyRecordMapper extends BaseMapper<IdempotencyRecord> {
}
