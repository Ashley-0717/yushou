package com.yushou.mapper.condition;

import java.util.List;

/**
 * 11.1 自然语言参与人解析：{@code AppUserMapper.selectActiveByEmailOrName} 的查询条件。
 *
 * <p>emailsLower / namesLower 为已小写化的待匹配集合，SQL 侧用 {@code LOWER(email) / LOWER(name) IN (...)}
 * 匹配（英文忽略大小写、中文等价精确），参数化占位符，无拼接注入风险。</p>
 */
public record AttendeeLookupCondition(long tenantId, List<String> emailsLower, List<String> namesLower) {
}
