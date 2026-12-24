package com.yushou.api.knowledge.dto;

/**
 * knowledge_base_acl 明细行（内部查询用）。
 */
public class AclRow {

    private String subjectType;
    private String subjectKey;

    public String getSubjectType() { return subjectType; }
    public void setSubjectType(String subjectType) { this.subjectType = subjectType; }
    public String getSubjectKey() { return subjectKey; }
    public void setSubjectKey(String subjectKey) { this.subjectKey = subjectKey; }
}
