package com.yushou.api.knowledge.dto;

/**
 * 文档-知识库关联投影（查询某篇文档所属的知识库列表）。
 */
public class DocumentKbRow {

    private Long documentId;
    private Long kbId;

    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
}
