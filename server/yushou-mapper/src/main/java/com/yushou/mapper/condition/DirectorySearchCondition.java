package com.yushou.mapper.condition;

/**
 * 参与人选择器：{@code AppUserMapper.searchActiveUsers} 的查询条件。
 *
 * @param tenantId 当前租户（严格租户隔离）
 * @param keyword  已小写化并转义 LIKE 通配符（{@code \} 为转义符）的关键字
 * @param limit    返回上限（调用方已钳制到 1~50）
 */
public record DirectorySearchCondition(long tenantId, String keyword, int limit) {
}
