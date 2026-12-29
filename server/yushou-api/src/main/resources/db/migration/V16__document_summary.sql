-- 8.6 文档 AI 摘要持久化：每个文档保留最新一份摘要结果，支持详情弹窗内生成/查看/重新生成
CREATE TABLE document_summary (
    id           BIGINT        PRIMARY KEY,
    tenant_id    BIGINT        NOT NULL,
    document_id  BIGINT        NOT NULL,
    summary      TEXT          NOT NULL DEFAULT '',
    citations    JSONB         NOT NULL DEFAULT '[]'::jsonb,
    focus        VARCHAR(500)  NOT NULL DEFAULT '',
    template_id  VARCHAR(64)   NOT NULL DEFAULT '',
    task_id      BIGINT,
    created_by   BIGINT,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_doc_summary_tenant_doc ON document_summary (tenant_id, document_id);
CREATE INDEX idx_doc_summary_tenant ON document_summary (tenant_id);
COMMENT ON TABLE document_summary IS '文档 AI 摘要（8.6）：每个文档保留最新一份，citations 存引用定位列表';
