package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.entity.AppUser;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AppUserMapper extends BaseMapper<AppUser> {
}
