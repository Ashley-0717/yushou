-- 8.6 文档摘要：记录进行中的摘要任务，用于同文档并发去重与刷新后回显"生成中"
ALTER TABLE document_summary
    ADD COLUMN generating_task_id    BIGINT,
    ADD COLUMN generating_started_at TIMESTAMPTZ;

COMMENT ON COLUMN document_summary.generating_task_id IS '进行中的摘要任务 ID（同文档并发去重；完成/失败后清空）';
COMMENT ON COLUMN document_summary.generating_started_at IS '摘要任务开始时间，超过 10 分钟视为失效可重新占用';
