package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.ContentSafetyRule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * B5 内容安全敏感词规则（全局表 content_safety_rule）。
 */
@Mapper
@Component("contentSafetyRuleMapper")
public interface ContentSafetyRuleMapper extends BaseMapper<ContentSafetyRule> {

    /** 查询全部启用且未删除的规则（供守卫周期刷新缓存）。 */
    @Select("SELECT * FROM content_safety_rule WHERE deleted_at IS NULL AND enabled = TRUE ORDER BY id")
    List<ContentSafetyRule> selectEnabledRules();
}
