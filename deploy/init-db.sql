-- 初始化扩展（与 V1__init_schema.sql 头部一致；重复执行安全）
-- vector：知识问答 RAG 向量检索；pg_trgm：模糊搜索；pgcrypto：加密函数
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE EXTENSION IF NOT EXISTS pgcrypto;
