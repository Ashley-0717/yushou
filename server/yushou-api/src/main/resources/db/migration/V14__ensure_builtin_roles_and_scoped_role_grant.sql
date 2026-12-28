-- =============================================================================
-- 御助手 补齐内置角色并调整角色授予口径（Flyway V14 迁移，可重复幂等）
-- 口径（2026-12-28 确认）：
--   1) 每个租户都应具备 6 个内置角色（员工/部门主管/管理者/知识库管理员/平台管理员/安全审计员），
--      缺失的按 V9/V10 最终权限口径补齐（已有租户之前仅初始化了 3 个角色）；
--   2) 部门主管（DEPT_MANAGER）新增 查看用户（admin:user:read）与管理用户（admin:user:write），
--      仅可查看本部门成员并为本部门成员授予员工（EMPLOYEE）角色；
--   3) 管理者（EXECUTIVE）可授予 员工/部门主管/管理者/安全审计员 4 个角色；
--   4) 平台管理员（PLATFORM_ADMIN）可授予全部角色。
-- 说明：V2/V3/V9/V10/V11 已执行，不修改历史脚本；本脚本仅补齐角色与更新授权。
-- =============================================================================

-- 1) 补齐缺失的内置角色（按租户 + code 判重，ID 取当前最大 ID 递增避免冲突）
INSERT INTO role (id, tenant_id, code, name, description, system_flag, data_scope, permission_codes, dept_ids)
SELECT (SELECT COALESCE(MAX(id), 0) FROM role) + ROW_NUMBER() OVER (ORDER BY t.id), t.id,
       'EMPLOYEE', '员工', '默认员工角色，数据范围仅本人', TRUE, 'SELF',
       '["document:process","document:read","document:upload","export:create","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:read","work_item:read"]'::jsonb,
       '[]'::jsonb
FROM tenant t
WHERE NOT EXISTS (
    SELECT 1 FROM role r WHERE r.tenant_id = t.id AND r.code = 'EMPLOYEE' AND r.deleted_at IS NULL
);

INSERT INTO role (id, tenant_id, code, name, description, system_flag, data_scope, permission_codes, dept_ids)
SELECT (SELECT COALESCE(MAX(id), 0) FROM role) + ROW_NUMBER() OVER (ORDER BY t.id), t.id,
       'DEPT_MANAGER', '部门主管', '查看授权部门范围数据，可管理知识库，可为本部门成员授予员工角色', TRUE, 'DEPT',
       '["admin:user:read","admin:user:write","document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb,
       '[]'::jsonb
FROM tenant t
WHERE NOT EXISTS (
    SELECT 1 FROM role r WHERE r.tenant_id = t.id AND r.code = 'DEPT_MANAGER' AND r.deleted_at IS NULL
);

INSERT INTO role (id, tenant_id, code, name, description, system_flag, data_scope, permission_codes, dept_ids)
SELECT (SELECT COALESCE(MAX(id), 0) FROM role) + ROW_NUMBER() OVER (ORDER BY t.id), t.id,
       'EXECUTIVE', '管理者', '租户内全部业务权限（增删改查）、本租户用户管理与运营概览只读', TRUE, 'ALL',
       '["admin:metrics:read","admin:user:read","admin:user:write","document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb,
       '[]'::jsonb
FROM tenant t
WHERE NOT EXISTS (
    SELECT 1 FROM role r WHERE r.tenant_id = t.id AND r.code = 'EXECUTIVE' AND r.deleted_at IS NULL
);

INSERT INTO role (id, tenant_id, code, name, description, system_flag, data_scope, permission_codes, dept_ids)
SELECT (SELECT COALESCE(MAX(id), 0) FROM role) + ROW_NUMBER() OVER (ORDER BY t.id), t.id,
       'PLATFORM_ADMIN', '平台管理员', '平台级租户与账号管理（与审计员职责分离）', TRUE, 'ALL',
       '["admin:connector:manage","admin:eval:manage","admin:metrics:read","admin:model:manage","admin:prompt:manage","admin:role:manage","admin:tenant:read","admin:tenant:write","admin:user:read","admin:user:write","document:process","document:read","document:upload","export:create","kb:manage","kb:read","meeting:manage","meeting:read","schedule:manage","schedule:read","task:create","task:manage","task:read","work_item:manage","work_item:read"]'::jsonb,
       '[]'::jsonb
FROM tenant t
WHERE NOT EXISTS (
    SELECT 1 FROM role r WHERE r.tenant_id = t.id AND r.code = 'PLATFORM_ADMIN' AND r.deleted_at IS NULL
);

INSERT INTO role (id, tenant_id, code, name, description, system_flag, data_scope, permission_codes, dept_ids)
SELECT (SELECT COALESCE(MAX(id), 0) FROM role) + ROW_NUMBER() OVER (ORDER BY t.id), t.id,
       'KB_ADMIN', '知识库管理员', '负责知识库建设与权限配置', TRUE, 'ALL',
       '["document:process","document:read","document:upload","kb:manage","kb:read"]'::jsonb,
       '[]'::jsonb
FROM tenant t
WHERE NOT EXISTS (
    SELECT 1 FROM role r WHERE r.tenant_id = t.id AND r.code = 'KB_ADMIN' AND r.deleted_at IS NULL
);

INSERT INTO role (id, tenant_id, code, name, description, system_flag, data_scope, permission_codes, dept_ids)
SELECT (SELECT COALESCE(MAX(id), 0) FROM role) + ROW_NUMBER() OVER (ORDER BY t.id), t.id,
       'SECURITY_AUDITOR', '安全审计员', '只读查询与导出审计日志', TRUE, 'ALL',
       '["admin:audit:read","audit:export"]'::jsonb,
       '[]'::jsonb
FROM tenant t
WHERE NOT EXISTS (
    SELECT 1 FROM role r WHERE r.tenant_id = t.id AND r.code = 'SECURITY_AUDITOR' AND r.deleted_at IS NULL
);

-- 2) 部门主管：补充查看/管理用户权限（仅本部门员工角色分配由服务层约束）
UPDATE role
SET permission_codes = (permission_codes - 'admin:user:read' - 'admin:user:write')
        || '["admin:user:read","admin:user:write"]'::jsonb,
    version = version + 1,
    updated_at = now()
WHERE code = 'DEPT_MANAGER'
  AND deleted_at IS NULL
  AND NOT (permission_codes @> '["admin:user:read","admin:user:write"]'::jsonb);

UPDATE role
SET description = '查看授权部门范围数据，可管理知识库，可为本部门成员授予员工角色',
    version = version + 1,
    updated_at = now()
WHERE code = 'DEPT_MANAGER'
  AND deleted_at IS NULL
  AND description IS DISTINCT FROM '查看授权部门范围数据，可管理知识库，可为本部门成员授予员工角色';
