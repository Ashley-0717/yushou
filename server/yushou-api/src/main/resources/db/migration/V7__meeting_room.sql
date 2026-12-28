-- 会议位置（会议室）字典：供创建/编辑日程时下拉选择，表保持最小字段集
CREATE TABLE meeting_room (
    id         BIGINT       PRIMARY KEY,
    tenant_id  BIGINT       NOT NULL,
    name       VARCHAR(100) NOT NULL,
    status     VARCHAR(12)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_meeting_room_tenant_name ON meeting_room (tenant_id, name);
CREATE INDEX idx_meeting_room_tenant_status ON meeting_room (tenant_id, status);
COMMENT ON TABLE meeting_room IS '会议位置/会议室字典：租户内可选地点，name 即展示名称；停用用 status=DISABLED';

-- 为现有租户初始化默认会议位置（新租户由业务侧按需补充）
INSERT INTO meeting_room (id, tenant_id, name)
SELECT (row_number() OVER (ORDER BY t.id, d.ord))::bigint, t.id, d.name
FROM tenant t
CROSS JOIN (VALUES (1, '会议室A'), (2, '会议室B'), (3, '线上会议')) AS d(ord, name);
