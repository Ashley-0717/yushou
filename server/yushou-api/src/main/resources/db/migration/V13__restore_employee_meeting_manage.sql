-- =============================================================================
-- 御助手 恢复员工会议管理权限（Flyway V13 迁移，可重复幂等）
-- 背景：V10 移除了员工（EMPLOYEE）的 meeting:manage，导致员工账号无法创建会议、
--       上传录音转写、生成/保存/分发纪要，会议纪要页面录音上传入口也被隐藏。
-- 处理：为内置角色 EMPLOYEE 恢复 meeting:manage（保留其他权限不变）。
-- =============================================================================

UPDATE role
SET permission_codes = permission_codes || '["meeting:manage"]'::jsonb,
    version = version + 1,
    updated_at = now()
WHERE code = 'EMPLOYEE'
  AND deleted_at IS NULL
  AND NOT (permission_codes @> '["meeting:manage"]'::jsonb);
