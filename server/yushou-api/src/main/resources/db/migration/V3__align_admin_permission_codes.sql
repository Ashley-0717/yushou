-- =============================================================================
-- 御助手 权限码对齐（Flyway V3 迁移，可重复幂等）
-- 背景：第十五章 AdminCodes 使用 5 个 V2 seed 中缺失的权限码：
--   admin:tenant:read / admin:tenant:write / admin:user:read / admin:user:write / admin:metrics:read
-- 后果：PLATFORM_ADMIN 即使拥有 V2 seed 的全部权限，调用租户/用户/运营概览端点仍会 403 A0301。
-- 处理：补齐权限目录，并把 5 个权限码授予 PLATFORM_ADMIN（另按 15.9 给 EXECUTIVE 只读运营概览）。
-- 说明：不修改已应用的 V2 迁移文件，避免破坏线上库的 Flyway checksum 校验。
-- =============================================================================

INSERT INTO permission (code, module, module_name, name, description, sort_no) VALUES
('admin:tenant:read',  'admin', '管理后台', '查看租户',   '查看租户列表与详情', 201),
('admin:tenant:write', 'admin', '管理后台', '管理租户',   '创建、修改、停用租户', 202),
('admin:user:read',    'admin', '管理后台', '查看用户',   '查看用户列表与成员详情', 211),
('admin:user:write',   'admin', '管理后台', '管理用户',   '修改用户状态与角色分配', 212),
('admin:metrics:read', 'admin', '管理后台', '运营概览',   '查看运营指标概览', 271)
ON CONFLICT (code) DO NOTHING;

-- 平台管理员：补齐 5 个权限码（保留原有 admin:tenant:manage / admin:org:manage 以兼容 V2 口径）
UPDATE role
SET permission_codes = (
        SELECT jsonb_agg(DISTINCT value ORDER BY value)
        FROM jsonb_array_elements_text(
            permission_codes || '["admin:tenant:read","admin:tenant:write","admin:user:read","admin:user:write","admin:metrics:read"]'::jsonb
        ) AS t(value)
    ),
    version = version + 1,
    updated_at = now()
WHERE code = 'PLATFORM_ADMIN'
  AND deleted_at IS NULL
  AND NOT permission_codes @> '["admin:tenant:read","admin:tenant:write","admin:user:read","admin:user:write","admin:metrics:read"]'::jsonb;

-- 管理者：15.9 运营概览要求 admin:metrics:read（只读）
UPDATE role
SET permission_codes = (
        SELECT jsonb_agg(DISTINCT value ORDER BY value)
        FROM jsonb_array_elements_text(permission_codes || '["admin:metrics:read"]'::jsonb) AS t(value)
    ),
    version = version + 1,
    updated_at = now()
WHERE code = 'EXECUTIVE'
  AND deleted_at IS NULL
  AND NOT permission_codes @> '["admin:metrics:read"]'::jsonb;
