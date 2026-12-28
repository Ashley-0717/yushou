package com.yushou.api.knowledge.dto;

import java.util.List;

/**
 * 7.11 知识库可见范围选择器选项：当前租户的部门、角色与在职成员（仅最小字段，供下拉选择）。
 */
public record AclOptionsResponse(
        List<DepartmentOption> departments,
        List<RoleOption> roles,
        List<MemberOption> members) {

    /** 部门选项：deptId 为 ACL 中 DEPT 的 subjectKey。 */
    public record DepartmentOption(String deptId, String name) {
    }

    /** 角色选项：code 为 ACL 中 ROLE 的 subjectKey。 */
    public record RoleOption(String code, String name) {
    }

    /** 成员选项：userId 为 ACL 中 USER 的 subjectKey。 */
    public record MemberOption(String userId, String name) {
    }
}
