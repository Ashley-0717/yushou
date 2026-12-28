-- =============================================================================
-- 御助手 角色权限微调（Flyway V10 迁移，可重复幂等）
-- 口径（2026-12-28 确认）：
--   1) 员工（EMPLOYEE）：移除 管理待办（work_item:manage）与管理会议（meeting:manage），保留查看待办/查看会议；
--   2) 部门主管（DEPT_MANAGER）：新增 管理知识库（kb:manage）；
--   3) 管理者（EXECUTIVE）：新增 查看用户（admin:user:read）与管理用户（admin:user:write），用户管理仅限本租户；
--   4) 知识库管理员、平台管理员、安全审计员授权不变。
-- 说明：V2/V3/V9 为既有脚本，不修改历史脚本；本脚本仅更新内置角色授权与描述。
-- =============================================================================

-- 员工：移除管理待办、管理会议（保留查看待办、查看会议）
UPDATE role
SET permission_codes = '["document:process","document:read","document:upload","export:create","kb:read","meeting:read","schedule:manage","schedule:read","task:create","task:read","work_item:read"]'::jsonb,
    version = version + 1,
    updated_at = now()
WHERE code = 'EMPLOYEE'
  AND deleted_at IS NULL
  AND permission_codes <> '["document:process","document:read","document:upload","export:create","kb:read","meeting:read","schedule:manage","schedule:read","task:create","task:read","work_item:read"]'::jsonb;

-- 部门主管：新增管理知识库
UPDATE role
SET permission_codes = '["document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb,
    version = version + 1,
    updated_at = now()
WHERE code = 'DEPT_MANAGER'
  AND deleted_at IS NULL
  AND permission_codes <> '["document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb;

UPDATE role
SET description = '查看授权部门范围数据，可管理知识库',
    version = version + 1,
    updated_at = now()
WHERE code = 'DEPT_MANAGER'
  AND deleted_at IS NULL
  AND description IS DISTINCT FROM '查看授权部门范围数据，可管理知识库';

-- 管理者：新增查看用户、管理用户（仅本租户）
UPDATE role
SET permission_codes = '["admin:metrics:read","admin:user:read","admin:user:write","document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb,
    version = version + 1,
    updated_at = now()
WHERE code = 'EXECUTIVE'
  AND deleted_at IS NULL
  AND permission_codes <> '["admin:metrics:read","admin:user:read","admin:user:write","document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb;

UPDATE role
SET description = '租户内全部业务权限（增删改查）、本租户用户管理与运营概览只读',
    version = version + 1,
    updated_at = now()
WHERE code = 'EXECUTIVE'
  AND deleted_at IS NULL
  AND description IS DISTINCT FROM '租户内全部业务权限（增删改查）、本租户用户管理与运营概览只读';
