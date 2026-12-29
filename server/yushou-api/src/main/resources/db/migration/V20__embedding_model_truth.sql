-- V20（B1 真实 embedding）：模型标识真值化 + 重建任务携带目标模型
-- 编号说明：原稿为 V18；合并 origin/dev 时 V18 已被 content_safety_rule 占用，重编号为 V19；
--           随后 dev 统一对话入口占用 V19（conversation_channel），再重编号为 V20。
-- 口径：knowledge_base.embedding_model 定义为「当前活跃索引的模型」（真值）——
--       检索按它嵌入查询、索引按它嵌入切片，任何时刻查询向量与切片向量同模型。
--       模型迁移经 7.9 重建索引携带目标模型完成：worker 用目标模型写新版本切片，
--       成功后原子切换 index_version 并回写 embedding_model；失败保留旧索引与旧模型。

-- 1) 重建任务增加目标模型列（空串 = 沿用知识库当前活跃模型）
ALTER TABLE knowledge_base_reindex_job
    ADD COLUMN IF NOT EXISTS target_embedding_model VARCHAR(64) NOT NULL DEFAULT '';

COMMENT ON COLUMN knowledge_base_reindex_job.target_embedding_model IS
    'B1：本次重建的目标嵌入模型（local-hash-1.0 或 text-embedding-*）；空串表示沿用知识库当前活跃模型';

-- 2) 存量标识真值化：现有向量全部为本地哈希，标识不得宣称真实模型
--    （数据修正，不动 version/updated_at，避免影响用户编辑乐观锁）
UPDATE knowledge_base
   SET embedding_model = 'local-hash-1.0'
 WHERE embedding_model IS DISTINCT FROM 'local-hash-1.0';

COMMENT ON COLUMN knowledge_base.embedding_model IS
    'B1：当前活跃索引的嵌入模型（真值）。检索按它嵌入查询、索引按它嵌入切片；模型迁移经 7.9 重建原子切换并回写';