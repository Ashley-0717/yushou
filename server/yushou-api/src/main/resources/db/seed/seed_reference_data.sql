-- =============================================================================
-- 御助手 初始参考数据（手工执行，非 Flyway；可重复执行）
-- 适用：V1__init_schema.sql 建表后的空库。
-- 执行：psql -U yushou -d yushou -v ON_ERROR_STOP=1 -f seed_reference_data.sql
-- 内容：权限目录、演示租户/部门/用户/飞书身份绑定、角色与授权、3 条演示通知。
-- 说明：演示用户的飞书 open_id 与 application.yml 的 yushou.auth.feishu.mock-open-id 对应，
--       供本地 mock 登录使用；正式上线请按真实飞书通讯录同步/管理员邀请写入用户数据。
-- =============================================================================

BEGIN;

-- ---------------------------------------------------------------------------
-- 1. 权限目录（平台级字典）
-- ---------------------------------------------------------------------------
INSERT INTO permission (code, module, module_name, name, description, sort_no) VALUES
('task:create',        'task',     '任务中心', '创建任务',     '手工创建或发起智能体任务', 10),
('task:read',          'task',     '任务中心', '查看任务',     '查看任务、步骤、事件与产物', 20),
('task:manage',        'task',     '任务中心', '管理任务',     '取消、重试、接管任务', 30),
('work_item:read',     'work_item','任务协同', '查看待办',     '查看待办列表与详情', 40),
('work_item:manage',   'work_item','任务协同', '管理待办',     '创建、修改、完成、同步待办', 50),
('kb:read',            'kb',       '知识库',   '查看知识库',   '检索与查看有权限的知识库', 60),
('kb:manage',          'kb',       '知识库',   '管理知识库',   '创建、修改、删除知识库及重建索引', 70),
('document:upload',    'document', '文档处理', '上传文档',     '上传个人/知识库文档', 80),
('document:read',      'document', '文档处理', '查看文档',     '查看文档与解析结果', 90),
('document:process',   'document', '文档处理', '处理文档',     '摘要、比对、生成初稿', 100),
('meeting:read',       'meeting',  '会议纪要', '查看会议',     '查看会议、转写与纪要', 110),
('meeting:manage',     'meeting',  '会议纪要', '管理会议',     '创建会议、转写、生成与分发纪要', 120),
('schedule:read',      'schedule', '日程管理', '查看日程',     '查看日程与忙闲', 130),
('schedule:manage',    'schedule', '日程管理', '管理日程',     '创建、修改、取消日程', 140),
('export:create',      'export',   '文件与导出', '创建导出',   '导出任务与下载导出文件', 150),
('admin:tenant:manage','admin',    '管理后台', '租户管理',     '平台管理员创建/停用租户', 200),
('admin:org:manage',   'admin',    '管理后台', '组织与用户管理','通讯录同步、用户状态与角色', 210),
('admin:role:manage',  'admin',    '管理后台', '角色权限管理', '维护角色与权限码', 220),
('admin:model:manage', 'admin',    '管理后台', '模型与路由管理','维护模型配置与场景路由', 230),
('admin:prompt:manage','admin',    '管理后台', 'Prompt 管理',  '维护与发布 Prompt 版本', 240),
('admin:connector:manage','admin', '管理后台', '连接器与工具', '维护连接器凭据与工具注册', 250),
('admin:eval:manage',  'admin',    '管理后台', '评测管理',     '维护评测集与评测运行', 260),
('admin:audit:read',   'admin',    '管理后台', '审计查询',     '查询审计日志', 270),
('audit:export',       'audit',    '安全审计', '审计导出',     '导出审计日志', 280)
ON CONFLICT (code) DO NOTHING;

-- ---------------------------------------------------------------------------
-- 2. 演示租户 / 部门 / 用户 / 飞书身份
-- ---------------------------------------------------------------------------
INSERT INTO tenant (id, name, status, feishu_tenant_key, contact_name, contact_email)
VALUES (1938471029384750000, '示例科技有限公司', 'ACTIVE', 'feishu_demo_tenant', '林晓彤', 'linxiaotong@example.com')
ON CONFLICT DO NOTHING;

INSERT INTO department (id, tenant_id, parent_id, name, sort_no, path, depth, status)
VALUES (1938471029384750100, 1938471029384750000, NULL, '产品部', 10, '/1938471029384750100/', 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

INSERT INTO app_user (id, tenant_id, dept_id, name, email, mobile_cipher, avatar_url, status,
                      session_version, language, time_zone,
                      notification_channels, quiet_hours, default_template_ids)
VALUES (1938471029384751001, 1938471029384750000, 1938471029384750100, '林晓彤',
        'linxiaotong@example.com', '', 'https://example.feishu.cn/avatar/demo-linxiaotong.png',
        'ACTIVE', 3, 'zh-CN', 'Asia/Shanghai',
        '{"inApp":true,"feishuIm":true,"email":false}'::jsonb,
        '{"enabled":false,"start":"22:00","end":"08:00"}'::jsonb,
        '{}'::jsonb)
ON CONFLICT DO NOTHING;

INSERT INTO user_identity (id, tenant_id, user_id, provider, open_id, union_id)
VALUES (1938471029384751101, 1938471029384750000, 1938471029384751001, 'FEISHU',
        'ou_mock_linxiaotong', 'on_mock_linxiaotong')
ON CONFLICT DO NOTHING;

-- 知识库管理员演示用户（KB_ADMIN）：管理 7.2~7.9 需要 kb:manage，默认演示员工无该权限。
-- 使用方式：启动时设置 FEISHU_MOCK_OPEN_ID=ou_mock_kbadmin FEISHU_MOCK_UNION_ID=on_mock_kbadmin 并用该身份登录。
INSERT INTO app_user (id, tenant_id, dept_id, name, email, avatar_url, status, session_version)
VALUES (1938471029384751201, 1938471029384750000, 1938471029384750100, '周知远',
        'zhouzhiyuan@example.com', 'https://example.feishu.cn/avatar/demo-zhouzhiyuan.png', 'ACTIVE', 1)
ON CONFLICT DO NOTHING;

INSERT INTO user_identity (id, tenant_id, user_id, provider, open_id, union_id)
VALUES (1938471029384751202, 1938471029384750000, 1938471029384751201, 'FEISHU',
        'ou_mock_kbadmin', 'on_mock_kbadmin')
ON CONFLICT DO NOTHING;

INSERT INTO user_role (tenant_id, user_id, role_id)
VALUES (1938471029384750000, 1938471029384751201, 1938471029384752005)
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------------
-- 3. 角色与授权（系统内置角色）
-- ---------------------------------------------------------------------------
INSERT INTO role (id, tenant_id, code, name, description, system_flag, data_scope,
                  permission_codes, dept_ids)
VALUES
(1938471029384752001, 1938471029384750000, 'EMPLOYEE', '员工', '默认员工角色，数据范围仅本人', TRUE, 'SELF',
 '["task:create","task:read","work_item:read","work_item:manage","kb:read","document:upload","document:read","document:process","meeting:read","meeting:manage","schedule:read","schedule:manage","export:create"]'::jsonb,
 '[]'::jsonb),
(1938471029384752002, 1938471029384750000, 'DEPT_MANAGER', '部门主管', '查看授权部门范围数据', TRUE, 'DEPT',
 '["task:create","task:read","task:manage","work_item:read","work_item:manage","kb:read","document:upload","document:read","document:process","meeting:read","meeting:manage","schedule:read","schedule:manage","export:create"]'::jsonb,
 '[]'::jsonb),
(1938471029384752003, 1938471029384750000, 'EXECUTIVE', '管理者', '租户范围汇总视图', TRUE, 'ALL',
 '["task:create","task:read","work_item:read","kb:read","document:read","meeting:read","schedule:read","export:create"]'::jsonb,
 '[]'::jsonb),
(1938471029384752004, 1938471029384750000, 'PLATFORM_ADMIN', '平台管理员', '平台级租户与账号管理（与审计员职责分离）', TRUE, 'ALL',
 '["admin:tenant:manage","admin:org:manage","admin:role:manage","admin:model:manage","admin:prompt:manage","admin:connector:manage","admin:eval:manage","task:read","kb:read"]'::jsonb,
 '[]'::jsonb),
(1938471029384752005, 1938471029384750000, 'KB_ADMIN', '知识库管理员', '负责知识库建设与权限配置', TRUE, 'ALL',
 '["kb:read","kb:manage","document:upload","document:read","document:process"]'::jsonb,
 '[]'::jsonb),
(1938471029384752006, 1938471029384750000, 'SECURITY_AUDITOR', '安全审计员', '只读查询与导出审计日志', TRUE, 'ALL',
 '["admin:audit:read","audit:export"]'::jsonb,
 '[]'::jsonb)
ON CONFLICT DO NOTHING;

INSERT INTO user_role (tenant_id, user_id, role_id)
VALUES (1938471029384750000, 1938471029384751001, 1938471029384752001)
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------------
-- 4. 演示通知（验证 6.3 / 6.4）
-- ---------------------------------------------------------------------------
INSERT INTO notification (id, tenant_id, user_id, message_type, title, content, biz_type, biz_id,
                          read_status, channels, created_at)
VALUES
(1938471029384753001, 1938471029384750000, 1938471029384751001, 'CONFIRM_REQUIRED',
 '有一条创建日程待你确认', '创建日程「产品评审会」需要你确认后才能写入飞书日历。', 'CONFIRMATION', 1938471029384753101,
 'UNREAD', '["IN_APP"]'::jsonb, now() - interval '30 minutes'),
(1938471029384753002, 1938471029384750000, 1938471029384751001, 'TASK_SUCCEEDED',
 '会议纪要已生成', '「产品评审会」录音已转写并生成纪要，请查看与确认分发。', 'TASK', 1938471029384753102,
 'UNREAD', '["IN_APP"]'::jsonb, now() - interval '2 hours'),
(1938471029384753003, 1938471029384750000, 1938471029384751001, 'SYSTEM',
 '欢迎使用御助手', '你已完成飞书账号绑定，可在工作台使用会议纪要、知识问答等场景。', '', NULL,
 'READ', '["IN_APP"]'::jsonb, now() - interval '1 day')
ON CONFLICT DO NOTHING;

COMMIT;
