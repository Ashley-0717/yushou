package com.yushou.model.dto;

import lombok.Data;

/**
 * 角色数据范围查询行：用户已绑定角色及其 data_scope / dept_ids（JSON 字符串）。
 *
 * <p>供统一数据范围解析服务 {@code DataScopeService} 使用，按最宽范围合并多角色。</p>
 */
@Data
public class RoleDataScopeRow {

    private String code;

    private String dataScope;

    /** JSONB 数组文本，如 ["1938471029384750100"]；非 CUSTOM_DEPT 时通常为 [] */
    private String deptIds;
}
