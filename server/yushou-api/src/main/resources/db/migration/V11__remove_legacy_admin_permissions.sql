-- =============================================================================
-- 御助手 清理历史遗留管理后台权限（Flyway V11 迁移，可重复幂等）
-- 背景：V2 种子的 admin:tenant:manage / admin:org:manage 已由 V3 的
--       admin:tenant:read / admin:tenant:write / admin:user:read / admin:user:write 取代，
--       没有任何接口校验旧权限码，属于无效权限目录项。
-- 处理：从所有角色授权中移除这两个权限码，并从 permission 目录删除。
-- =============================================================================

UPDATE role
SET permission_codes = permission_codes - 'admin:tenant:manage' - 'admin:org:manage',
    version = version + 1,
    updated_at = now()
WHERE deleted_at IS NULL
  AND (permission_codes @> '["admin:tenant:manage"]'::jsonb
       OR permission_codes @> '["admin:org:manage"]'::jsonb);

DELETE FROM permission
WHERE code IN ('admin:tenant:manage', 'admin:org:manage');
