-- =============================================================================
-- 御助手 角色权限口径对齐（Flyway V6 迁移，可重复幂等）
-- 口径（2026-12-28 确认）：
--   1) 管理者（EXECUTIVE）：拥有所在租户内全部业务权限（增删改查）与运营概览只读；
--   2) 平台管理员（PLATFORM_ADMIN）：除审计查询/导出外拥有全部权限，负责管理所有租户，是最高权限角色；
--   3) 安全审计员（SECURITY_AUDITOR）：保持仅拥有审计查询与导出，与平台管理员职责分离；
--   4) 知识库管理员（KB_ADMIN）：权限码不变，租户内全用户知识库的可见/可管由服务层按角色放开（仍严格同租户隔离）。
-- 说明：V2/V3 已执行，不修改历史脚本；本脚本仅更新内置角色授权与描述。
-- =============================================================================

-- 管理者：租户内全部业务权限（任务/待办/知识库/文档/会议/日程/导出）增删改查 + 运营概览只读
UPDATE role
SET permission_codes = '["admin:metrics:read","document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb,
    version = version + 1,
    updated_at = now()
WHERE code = 'EXECUTIVE'
  AND deleted_at IS NULL
  AND permission_codes <> '["admin:metrics:read","document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb;

UPDATE role
SET description = '租户内全部业务权限（增删改查）与运营概览只读',
    version = version + 1,
    updated_at = now()
WHERE code = 'EXECUTIVE'
  AND deleted_at IS NULL
  AND description IS DISTINCT FROM '租户内全部业务权限（增删改查）与运营概览只读';

-- 平台管理员：除审计查询/导出外拥有全部权限（管理后台 + 租户内全部业务），负责管理所有租户
UPDATE role
SET permission_codes = '["admin:connector:manage","admin:eval:manage","admin:metrics:read","admin:model:manage","admin:org:manage","admin:prompt:manage","admin:role:manage","admin:tenant:manage","admin:tenant:read","admin:tenant:write","admin:user:read","admin:user:write","document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb,
    version = version + 1,
    updated_at = now()
WHERE code = 'PLATFORM_ADMIN'
  AND deleted_at IS NULL
  AND permission_codes <> '["admin:connector:manage","admin:eval:manage","admin:metrics:read","admin:model:manage","admin:org:manage","admin:prompt:manage","admin:role:manage","admin:tenant:manage","admin:tenant:read","admin:tenant:write","admin:user:read","admin:user:write","document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb;

UPDATE role
SET description = '平台最高权限：管理所有租户与平台配置（不含审计查询/导出）',
    version = version + 1,
    updated_at = now()
WHERE code = 'PLATFORM_ADMIN'
  AND deleted_at IS NULL
  AND description IS DISTINCT FROM '平台最高权限：管理所有租户与平台配置（不含审计查询/导出）';
