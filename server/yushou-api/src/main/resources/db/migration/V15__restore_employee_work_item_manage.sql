-- =============================================================================
-- 御助手 恢复员工待办管理权限（Flyway V15 迁移，可重复幂等）
-- 背景：V10 移除了员工（EMPLOYEE）的 work_item:manage，导致日程管理侧栏
--       「添加待办」表单、待办详情编辑/删除/评论入口被隐藏且接口 403。
-- 处理：为内置角色 EMPLOYEE 恢复 work_item:manage（保留其他权限不变）。
-- =============================================================================

UPDATE role
SET permission_codes = permission_codes || '["work_item:manage"]'::jsonb,
    version = version + 1,
    updated_at = now()
WHERE code = 'EMPLOYEE'
  AND deleted_at IS NULL
  AND NOT (permission_codes @> '["work_item:manage"]'::jsonb);
