-- ============================================================================
-- 御助手 数据库初始化脚本 V1.0
-- 目标库：PostgreSQL 16 + pgvector 1.0（扩展 pg_trgm、pgcrypto）
-- 库名 / schema：yushou / public（共 47 张表）
--
-- 依据：《09_数据库设计文档 V1.0》
--   《02_需求分析书 V1.9》 / 《06_技术架构方案设计 V1.1》 / 《07_接口设计文档 V1.0》
--
-- 全局约定：
--   1) 主键 id BIGINT，应用层雪花生成；日志/事件类用 BIGSERIAL。
--   2) 所有业务表首列附近带 tenant_id BIGINT NOT NULL；
--      permission、tool_registry 两张平台字典表不带。
--   3) 不建物理外键与级联（阿里 Java 开发手册·索引规约），关联完整性由应用层保证。
--   4) 时间一律 TIMESTAMPTZ，默认 now()。
--   5) 逻辑删除：deleted_at TIMESTAMPTZ；唯一索引对逻辑删除用
--      WHERE deleted_at IS NULL 部分唯一索引。
--   6) 乐观锁：并发改表带 version INTEGER NOT NULL DEFAULT 0。
--   7) 枚举用 VARCHAR + CHECK，取值与《07 接口文档》附录 A 完全一致。
--   8) 敏感字段密文列以 _cipher 结尾，AES-GCM 加密，密钥不入库。
--   9) 金额单位为分；模型成本 cost_cent NUMERIC(16,4)。
--  10) 单表索引 <= 6 个；列表查询必须带 tenant_id 走复合索引。
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 0. 扩展
-- ----------------------------------------------------------------------------
CREATE EXTENSION IF NOT EXISTS vector;    -- pgvector
CREATE EXTENSION IF NOT EXISTS pg_trgm;   -- 关键词/模糊检索
CREATE EXTENSION IF NOT EXISTS pgcrypto;  -- 加密（gen_random_uuid 等）

-- ============================================================================
-- 一、租户与身份域（7 张）
-- ============================================================================

-- 1.1 租户（一个飞书企业）
CREATE TABLE tenant (
    id                BIGINT PRIMARY KEY,
    name              VARCHAR(128) NOT NULL,
    feishu_tenant_key VARCHAR(128) NOT NULL,
    status            VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE'
                      CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
    logo_url          VARCHAR(512),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
COMMENT ON COLUMN tenant.status IS 'ACTIVE/SUSPENDED/CLOSED；SUSPENDED 登录拦截返回 A0230，CLOSED 触发注销清理';
CREATE UNIQUE INDEX uk_tenant_feishu_key ON tenant (feishu_tenant_key) WHERE deleted_at IS NULL;

-- 1.2 部门（飞书通讯录同步，path 支持子树查询）
CREATE TABLE department (
    id                BIGINT PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    feishu_dept_id    VARCHAR(128) NOT NULL,
    name              VARCHAR(128) NOT NULL,
    parent_id         BIGINT,
    path              VARCHAR(1024),
    leader_user_id    BIGINT,
    sort_order        INTEGER      NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_department_feishu
    ON department (tenant_id, feishu_dept_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_department_parent ON department (tenant_id, parent_id);
COMMENT ON COLUMN department.path IS '如 /1/12/123/ 支持子树前缀查询';

-- 1.3 用户
CREATE TABLE app_user (
    id                BIGINT PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    feishu_open_id    VARCHAR(128),
    email             VARCHAR(256),
    name              VARCHAR(128) NOT NULL,
    avatar_url        VARCHAR(512),
    status            VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE'
                      CHECK (status IN ('ACTIVE', 'DISABLED', 'LEFT')),
    session_version   INTEGER      NOT NULL DEFAULT 0,
    theme             VARCHAR(16),
    language          VARCHAR(16),
    timezone          VARCHAR(64),
    notification_pref VARCHAR(32),
    display_pref      VARCHAR(32),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
COMMENT ON COLUMN app_user.session_version IS '每次禁用/改角色 +1，JWT 校验不一致即失效';
COMMENT ON COLUMN app_user.status IS 'LEFT 为离职';
CREATE UNIQUE INDEX uk_app_user_email
    ON app_user (tenant_id, email) WHERE email <> '' AND deleted_at IS NULL;
CREATE UNIQUE INDEX uk_app_user_feishu
    ON app_user (tenant_id, feishu_open_id) WHERE feishu_open_id IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX idx_app_user_status ON app_user (tenant_id, status);

-- 1.4 用户身份绑定（飞书 open_id/union_id + OAuth 令牌密文）
CREATE TABLE user_identity (
    id                  BIGINT PRIMARY KEY,
    tenant_id           BIGINT      NOT NULL,
    user_id             BIGINT      NOT NULL,
    identity_type       VARCHAR(16) NOT NULL DEFAULT 'FEISHU',
    open_id             VARCHAR(128) NOT NULL,
    union_id            VARCHAR(128),
    access_token_cipher TEXT,
    refresh_token_cipher TEXT,
    token_expires_at    TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at          TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_user_identity_open
    ON user_identity (tenant_id, open_id) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uk_user_identity_union
    ON user_identity (tenant_id, union_id) WHERE union_id IS NOT NULL AND union_id <> '' AND deleted_at IS NULL;
CREATE INDEX idx_user_identity_user ON user_identity (user_id);

-- 1.5 权限码字典（平台级，不带 tenant_id）
CREATE TABLE permission (
    id          BIGINT PRIMARY KEY,
    code        VARCHAR(64)  NOT NULL,
    module      VARCHAR(64)  NOT NULL,
    module_name VARCHAR(128) NOT NULL,
    name        VARCHAR(128) NOT NULL,
    description VARCHAR(512),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_permission_code ON permission (code);

-- 1.6 角色
CREATE TABLE role (
    id               BIGINT PRIMARY KEY,
    tenant_id        BIGINT      NOT NULL,
    code             VARCHAR(64) NOT NULL,
    name             VARCHAR(128) NOT NULL,
    data_scope       VARCHAR(16) NOT NULL DEFAULT 'SELF'
                     CHECK (data_scope IN ('SELF', 'DEPT', 'CUSTOM_DEPT', 'ALL')),
    permission_codes JSONB       NOT NULL DEFAULT '[]',
    dept_ids         JSONB       NOT NULL DEFAULT '[]',
    system_flag      BOOLEAN     NOT NULL DEFAULT false,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at       TIMESTAMPTZ
);
COMMENT ON COLUMN role.system_flag IS 'true 的内置角色 code 不允许改/删';
CREATE UNIQUE INDEX uk_role_code ON role (tenant_id, code) WHERE deleted_at IS NULL;

-- 1.7 用户-角色关联
CREATE TABLE user_role (
    id         BIGINT PRIMARY KEY,
    tenant_id  BIGINT      NOT NULL,
    user_id    BIGINT      NOT NULL,
    role_id    BIGINT      NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_user_role ON user_role (tenant_id, user_id, role_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_user_role_role ON user_role (tenant_id, role_id) WHERE deleted_at IS NULL;

-- ============================================================================
-- 二、文件与知识域（7 张）
-- ============================================================================

-- 2.1 文件元数据（内容在 MinIO）
CREATE TABLE file_object (
    id            BIGINT PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL,
    bucket        VARCHAR(64)  NOT NULL DEFAULT 'yushou-prod',
    object_key    VARCHAR(1024) NOT NULL,
    file_name     VARCHAR(512) NOT NULL,
    content_type  VARCHAR(128),
    size_bytes    BIGINT,
    sha256        VARCHAR(64),
    uploader_id   BIGINT,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at    TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_file_object_key ON file_object (tenant_id, object_key) WHERE deleted_at IS NULL;
CREATE INDEX idx_file_object_uploader ON file_object (tenant_id, uploader_id, created_at DESC);

-- 2.2 知识库
CREATE TABLE knowledge_base (
    id                BIGINT PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    name              VARCHAR(256) NOT NULL,
    description       TEXT,
    acl_scope         VARCHAR(16)  NOT NULL DEFAULT 'ALL'
                      CHECK (acl_scope IN ('ALL', 'DEPT', 'ROLE', 'USER', 'CUSTOM')),
    sensitivity_level VARCHAR(4)   NOT NULL DEFAULT 'L1'
                      CHECK (sensitivity_level IN ('L1', 'L2', 'L3')),
    embedding_model   VARCHAR(128),
    embedding_dim     INTEGER,
    index_status      VARCHAR(16)  NOT NULL DEFAULT 'READY'
                      CHECK (index_status IN ('READY', 'INDEXING', 'FAILED')),
    index_version     INTEGER      NOT NULL DEFAULT 1,
    owner_id          BIGINT,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
CREATE INDEX idx_kb_tenant ON knowledge_base (tenant_id, owner_id);
COMMENT ON COLUMN knowledge_base.acl_scope IS '只存模式，明细在 knowledge_base_acl（ALL 不写明细行）';

-- 2.3 知识库 ACL 明细
CREATE TABLE knowledge_base_acl (
    id           BIGINT PRIMARY KEY,
    tenant_id    BIGINT      NOT NULL,
    kb_id        BIGINT      NOT NULL,
    subject_type VARCHAR(16) NOT NULL CHECK (subject_type IN ('DEPT', 'ROLE', 'USER')),
    subject_id   BIGINT      NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at   TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_kb_acl
    ON knowledge_base_acl (tenant_id, kb_id, subject_type, subject_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_kb_acl_kb ON knowledge_base_acl (tenant_id, kb_id) WHERE deleted_at IS NULL;

-- 2.4 文档
CREATE TABLE document (
    id                BIGINT PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    file_id           BIGINT,
    title             VARCHAR(512) NOT NULL,
    source_type       VARCHAR(32),
    parse_status      VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                      CHECK (parse_status IN ('PENDING', 'PARSING', 'PARSED', 'FAILED')),
    parse_blocks      JSONB,
    parse_warnings    JSONB,
    effective_date    TIMESTAMPTZ,
    char_count        INTEGER,
    page_count        INTEGER,
    created_by        BIGINT,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
COMMENT ON COLUMN document.parse_blocks IS '完整解析结果（块类型/页码/sectionPath/table二维数组/OCR置信度），列表查询不返回';
COMMENT ON COLUMN document.parse_warnings IS '低置信度页提示';
CREATE INDEX idx_document_tenant ON document (tenant_id, created_at DESC);
CREATE INDEX idx_document_file ON document (file_id) WHERE deleted_at IS NULL;

-- 2.5 知识库-文档关联
CREATE TABLE knowledge_base_document (
    id            BIGINT PRIMARY KEY,
    tenant_id     BIGINT      NOT NULL,
    kb_id         BIGINT      NOT NULL,
    document_id   BIGINT      NOT NULL,
    index_status  VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                  CHECK (index_status IN ('PENDING', 'INDEXED', 'FAILED', 'SKIPPED')),
    index_version INTEGER     NOT NULL DEFAULT 1,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at    TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_kb_document ON knowledge_base_document (kb_id, document_id);
CREATE INDEX idx_kb_document_doc ON knowledge_base_document (document_id);
COMMENT ON COLUMN knowledge_base_document.document_id IS '反查该文档所属全部知识库';

-- 2.6 文档切片（含向量）
CREATE TABLE document_chunk (
    id                BIGINT PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL,
    kb_id             BIGINT        NOT NULL,
    document_id       BIGINT        NOT NULL,
    chunk_index       INTEGER       NOT NULL,
    index_version     INTEGER       NOT NULL DEFAULT 1,
    content           TEXT          NOT NULL,
    content_hash      VARCHAR(64),
    embedding         vector(1024)  NOT NULL,
    page_no           INTEGER,
    section_path      VARCHAR(512),
    sensitivity_level VARCHAR(4)    NOT NULL DEFAULT 'L1'
                      CHECK (sensitivity_level IN ('L1', 'L2', 'L3')),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
COMMENT ON COLUMN document_chunk.embedding IS 'Qwen text-embedding-v4，1024 维，余弦距离';
COMMENT ON COLUMN document_chunk.content_hash IS '增量重建跳过未变切片';
CREATE UNIQUE INDEX uk_chunk_doc_seq
    ON document_chunk (kb_id, document_id, index_version, chunk_index) WHERE deleted_at IS NULL;
CREATE INDEX idx_chunk_filter
    ON document_chunk (kb_id, index_version) WHERE deleted_at IS NULL;
CREATE INDEX idx_chunk_doc ON document_chunk (document_id);
CREATE INDEX idx_chunk_embedding_hnsw
    ON document_chunk USING hnsw (embedding vector_cosine_ops);
CREATE INDEX idx_chunk_content_trgm
    ON document_chunk USING gin (content gin_trgm_ops);

-- 2.7 重建索引任务
CREATE TABLE knowledge_base_reindex_job (
    id            BIGINT PRIMARY KEY,
    tenant_id     BIGINT      NOT NULL,
    kb_id         BIGINT      NOT NULL,
    from_version  INTEGER,
    to_version    INTEGER,
    status        VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                  CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    total_chunks  INTEGER,
    done_chunks   INTEGER,
    error_message TEXT,
    started_at    TIMESTAMPTZ,
    finished_at   TIMESTAMPTZ,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_reindex_kb ON knowledge_base_reindex_job (tenant_id, kb_id, created_at DESC);

-- ============================================================================
-- 三、对话域（3 张）
-- ============================================================================

-- 3.1 会话
CREATE TABLE conversation (
    id          BIGINT PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL,
    user_id     BIGINT       NOT NULL,
    title       VARCHAR(256),
    kb_id       BIGINT,
    status      VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
                CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ
);
CREATE INDEX idx_conversation_user ON conversation (tenant_id, user_id, updated_at DESC);

-- 3.2 消息
CREATE TABLE conversation_message (
    id                BIGINT PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    conversation_id   BIGINT       NOT NULL,
    role              VARCHAR(16)  NOT NULL CHECK (role IN ('USER', 'ASSISTANT', 'SYSTEM')),
    content           TEXT,
    citations         JSONB,
    attachments       JSONB,
    model_id          BIGINT,
    prompt_version_id BIGINT,
    token_in          INTEGER,
    token_out         INTEGER,
    elapsed_ms        INTEGER,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
CREATE INDEX idx_message_conv ON conversation_message (conversation_id, created_at);
COMMENT ON COLUMN conversation_message.citations IS '引用溯源，关联 document_chunk';

-- 3.3 回答反馈
CREATE TABLE message_feedback (
    id           BIGINT PRIMARY KEY,
    tenant_id    BIGINT      NOT NULL,
    message_id   BIGINT      NOT NULL,
    user_id      BIGINT      NOT NULL,
    rating       VARCHAR(8)  NOT NULL CHECK (rating IN ('UP', 'DOWN')),
    comment      TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_message_feedback ON message_feedback (message_id, user_id);
CREATE INDEX idx_message_feedback_msg ON message_feedback (tenant_id, message_id);
COMMENT ON COLUMN message_feedback.rating IS '评测活水来源';

-- ============================================================================
-- 四、编排与确认域（5 张）
-- ============================================================================

-- 4.1 智能体任务
CREATE TABLE task (
    id                BIGINT PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    user_id           BIGINT,
    conversation_id   BIGINT,
    code              VARCHAR(32),              -- 任务类型码
    title             VARCHAR(256) NOT NULL,
    description       TEXT,
    status            VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                      CHECK (status IN ('PENDING', 'RUNNING', 'WAITING_CONFIRM',
                                        'SUCCEEDED', 'FAILED', 'CANCELLED', 'TAKEN_OVER', 'EXPIRED')),
    input             JSONB,
    output_refs       JSONB,
    error             JSONB,
    taken_over_by     BIGINT,
    taken_over_at     TIMESTAMPTZ,
    elapsed_ms        INTEGER,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
COMMENT ON COLUMN task.status IS '8 态，与接口 3.2 状态机一致';
CREATE INDEX idx_task_my ON task (tenant_id, user_id, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_task_status ON task (tenant_id, status, updated_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_task_conv ON task (conversation_id, created_at DESC) WHERE deleted_at IS NULL;

-- 4.2 任务步骤
CREATE TABLE task_step (
    id              BIGINT PRIMARY KEY,
    tenant_id       BIGINT      NOT NULL,
    task_id         BIGINT      NOT NULL,
    seq             INTEGER     NOT NULL,
    name            VARCHAR(256),
    status          VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                    CHECK (status IN ('PENDING', 'RUNNING', 'WAITING_CONFIRM',
                                      'SUCCEEDED', 'FAILED', 'SKIPPED')),
    summary         VARCHAR(500),
    confirmation_id BIGINT,
    started_at      TIMESTAMPTZ,
    finished_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON COLUMN task_step.summary IS '限长 500 且要求脱敏';
CREATE UNIQUE INDEX uk_task_step_seq ON task_step (task_id, seq);
COMMENT ON COLUMN task_step.confirmation_id IS 'WAITING_CONFIRM 时指向确认单';

-- 4.3 任务事件流（SSE 重放）
CREATE TABLE task_event (
    id        BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT       NOT NULL,
    task_id   BIGINT       NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    payload   JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON COLUMN task_event.id IS 'BIGSERIAL 单调递增，直接作为 SSE Last-Event-ID';
COMMENT ON COLUMN task_event.event_type IS 'task.started/step.updated/message.delta/confirmation.required/task.completed 等，与前端约定不设 CHECK';
CREATE INDEX idx_task_event_task ON task_event (task_id, id);

-- 4.4 人工确认单
CREATE TABLE confirmation (
    id                 BIGINT PRIMARY KEY,
    tenant_id          BIGINT      NOT NULL,
    task_id            BIGINT,
    confirmation_type  VARCHAR(32) NOT NULL,
    title              VARCHAR(256),
    payload            JSONB,
    status             VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                       CHECK (status IN ('PENDING', 'EXECUTING', 'EXECUTED', 'FAILED', 'EXPIRED', 'CANCELLED', 'CANCELLED_BY_USER')),
    decision           JSONB,
    execution_result   JSONB,
    expiry_dt          TIMESTAMPTZ,
    expires_at         TIMESTAMPTZ,
    created_by         BIGINT,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    version            INTEGER     NOT NULL DEFAULT 0
);
COMMENT ON COLUMN confirmation.confirmation_type IS '8 种，含 DOCUMENT_DELETE、APPROVAL_SUBMIT 等';
COMMENT ON COLUMN confirmation.decision IS '{decision, decidedBy, decidedByName, decidedAt, comment}';
COMMENT ON COLUMN confirmation.execution_result IS '外部回执（如飞书 externalId、失败项）';
CREATE INDEX idx_confirmation_pending ON confirmation (tenant_id, status, expires_at);
CREATE INDEX idx_confirmation_task ON confirmation (task_id);

-- 4.5 写接口幂等记录
CREATE TABLE idempotency_record (
    id               BIGINT PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL,
    method           VARCHAR(16)   NOT NULL,
    path             VARCHAR(512)  NOT NULL,
    idempotency_key  VARCHAR(128)  NOT NULL,
    request_hash     VARCHAR(64),
    status           VARCHAR(16)   NOT NULL DEFAULT 'PROCESSING'
                     CHECK (status IN ('PROCESSING', 'COMPLETED', 'CONFLICT')),
    response_code    INTEGER,
    response_body    TEXT,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    expires_at       TIMESTAMPTZ   NOT NULL
);
CREATE UNIQUE INDEX uk_idem
    ON idempotency_record (tenant_id, method, path, idempotency_key);
CREATE INDEX idx_idem_expiry ON idempotency_record (expires_at);
COMMENT ON COLUMN idempotency_record.request_hash IS '请求体哈希不同返回幂等冲突错误码';

-- ============================================================================
-- 五、会议域（5 张）
-- ============================================================================

-- 5.1 会议
CREATE TABLE meeting (
    id                   BIGINT PRIMARY KEY,
    tenant_id            BIGINT       NOT NULL,
    host_id              BIGINT,
    subject              VARCHAR(512) NOT NULL,
    start_time           TIMESTAMPTZ,
    end_time             TIMESTAMPTZ,
    participants         JSONB,
    participant_count    INTEGER      NOT NULL DEFAULT 0,
    related_schedule_id  BIGINT,
    calendar_event_id    VARCHAR(128),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at           TIMESTAMPTZ
);
COMMENT ON COLUMN meeting.participants IS '[{participantId,userId?,name,email,attendeeType}]';
CREATE INDEX idx_meeting_host ON meeting (tenant_id, host_id, start_time DESC) WHERE deleted_at IS NULL;

-- 5.2 转写记录
CREATE TABLE meeting_transcription (
    id            BIGINT PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL,
    meeting_id    BIGINT       NOT NULL,
    source_type   VARCHAR(16)  NOT NULL CHECK (source_type IN ('UPLOAD', 'FEISHU_MINUTES')),
    speakers      JSONB,
    status        VARCHAR(16)  NOT NULL DEFAULT 'PENDING'
                  CHECK (status IN ('PENDING', 'TRANSCRIBING', 'DONE', 'FAILED', 'ARCHIVED')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at    TIMESTAMPTZ
);
COMMENT ON COLUMN meeting_transcription.speakers IS '说话人列表';
CREATE INDEX idx_transcription_meeting ON meeting_transcription (meeting_id, created_at DESC);

-- 5.3 转写分段
CREATE TABLE transcript_segment (
    id                  BIGINT PRIMARY KEY,
    tenant_id           BIGINT      NOT NULL,
    transcription_id    BIGINT      NOT NULL,
    seq                 INTEGER     NOT NULL,
    speaker_name        VARCHAR(128),
    content             TEXT        NOT NULL,
    start_ms            INTEGER,
    end_ms              INTEGER,
    source_segment_id   VARCHAR(128),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON COLUMN transcript_segment.source_segment_id IS '按源分段回溯，便于批量校正';
CREATE INDEX idx_segment_transcription ON transcript_segment (transcription_id, seq);
CREATE INDEX idx_segment_speaker ON transcript_segment (tenant_id, speaker_name);

-- 5.4 当前纪要（每会议一行）
CREATE TABLE meeting_minute (
    id              BIGINT PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL,
    meeting_id      BIGINT       NOT NULL,
    version         INTEGER      NOT NULL DEFAULT 1,
    title           VARCHAR(512),
    content         TEXT,
    action_items    JSONB,
    status          VARCHAR(16)  NOT NULL DEFAULT 'DRAFT'
                    CHECK (status IN ('DRAFT', 'CONFIRMED')),
    generated_by    VARCHAR(16)  CHECK (generated_by IN ('AI', 'MANUAL')),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at      TIMESTAMPTZ
);
COMMENT ON COLUMN meeting_minute.action_items IS 'ownerPending/duePending/confirmed 标记对应前端高亮';
COMMENT ON COLUMN meeting_minute.status IS 'CONFIRMED 只能经分发确认单置位';
CREATE UNIQUE INDEX uk_minute_meeting ON meeting_minute (meeting_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_minute_tenant ON meeting_minute (tenant_id, updated_at DESC);

-- 5.5 纪要版本快照
CREATE TABLE meeting_minute_version (
    id            BIGINT PRIMARY KEY,
    tenant_id     BIGINT      NOT NULL,
    meeting_id    BIGINT      NOT NULL,
    minute_id     BIGINT      NOT NULL,
    version       INTEGER     NOT NULL,
    content       TEXT,
    action_items  JSONB,
    created_by    BIGINT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_minute_version ON meeting_minute_version (minute_id, version);

-- ============================================================================
-- 六、日程与待办域（4 张）
-- ============================================================================

-- 6.1 日程草稿
CREATE TABLE schedule_draft (
    id             BIGINT PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL,
    user_id        BIGINT,
    raw_text       TEXT,
    conflicts      JSONB,
    alternatives   JSONB,
    missing_fields JSONB,
    status         VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                   CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED', 'EXPIRED')),
    source_draft_id BIGINT,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at     TIMESTAMPTZ
);
CREATE INDEX idx_schedule_draft_user ON schedule_draft (tenant_id, user_id, created_at DESC);

-- 6.2 日程
CREATE TABLE schedule (
    id                BIGINT PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    organizer_id      BIGINT,
    title             VARCHAR(512) NOT NULL,
    description       TEXT,
    start_time        TIMESTAMPTZ,
    end_time          TIMESTAMPTZ,
    location          VARCHAR(256),
    participants      JSONB,
    source_draft_id   BIGINT,
    external_event_id VARCHAR(128),
    sync_status       VARCHAR(16)  NOT NULL DEFAULT 'PENDING_CONFIRM'
                      CHECK (sync_status IN ('PENDING_CONFIRM', 'SYNCED', 'SYNC_FAILED')),
    status            VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE'
                      CHECK (status IN ('ACTIVE', 'CANCELLED')),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_schedule_external
    ON schedule (tenant_id, external_event_id) WHERE external_event_id IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX idx_schedule_organizer ON schedule (tenant_id, organizer_id, start_time DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_schedule_time
    ON schedule (tenant_id, start_time, end_time) WHERE status = 'ACTIVE';

-- 6.3 业务待办（与 task 分表）
CREATE TABLE work_item (
    id              BIGINT PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL,
    owner_id        BIGINT,
    creator_id      BIGINT,
    title           VARCHAR(512) NOT NULL,
    description     TEXT,
    due_time        TIMESTAMPTZ,
    priority        VARCHAR(8)   DEFAULT 'MEDIUM'
                    CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT')),
    status          VARCHAR(16)  NOT NULL DEFAULT 'TODO'
                    CHECK (status IN ('TODO', 'DOING', 'DONE')),
    source_type     VARCHAR(32),
    source_id       BIGINT,
    sync_status     VARCHAR(16)  NOT NULL DEFAULT 'PENDING_SYNC'
                    CHECK (sync_status IN ('PENDING_SYNC', 'SYNCED', 'SYNC_FAILED', 'NO_SYNC', 'PENDING_SYNC_UPDATE', 'FAILED')),
    external_task_id VARCHAR(128),
    completed_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at      TIMESTAMPTZ
);
COMMENT ON COLUMN work_item.sync_status IS '6 态，PENDING_SYNC 表示平台改过待推飞书';
COMMENT ON COLUMN work_item.completed_at IS '转 DONE 写入、重开清空';
CREATE INDEX idx_work_item_owner ON work_item (tenant_id, owner_id, status, due_time) WHERE deleted_at IS NULL;
CREATE INDEX idx_work_item_creator ON work_item (tenant_id, creator_id, created_at DESC) WHERE deleted_at IS NULL;

-- 6.4 待办评论
CREATE TABLE work_item_comment (
    id          BIGINT PRIMARY KEY,
    tenant_id   BIGINT      NOT NULL,
    work_item_id BIGINT     NOT NULL,
    user_id     BIGINT,
    content     TEXT        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ
);
CREATE INDEX idx_work_item_comment ON work_item_comment (work_item_id, created_at);

-- ============================================================================
-- 七、集成与系统域（8 张）
-- ============================================================================

-- 7.1 连接器配置
CREATE TABLE connector (
    id                 BIGINT PRIMARY KEY,
    tenant_id          BIGINT       NOT NULL,
    connector_type     VARCHAR(32)  NOT NULL,
    name               VARCHAR(256) NOT NULL,
    config             JSONB,
    credential_cipher  TEXT,
    status             VARCHAR(16)  NOT NULL DEFAULT 'ENABLED'
                       CHECK (status IN ('ENABLED', 'DISABLED')),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at         TIMESTAMPTZ
);
CREATE INDEX idx_connector_tenant ON connector (tenant_id, connector_type) WHERE deleted_at IS NULL;

-- 7.2 工具注册表（平台级，不带 tenant_id）
CREATE TABLE tool_registry (
    id            BIGINT PRIMARY KEY,
    tool_code     VARCHAR(64)   NOT NULL,
    name          VARCHAR(128)  NOT NULL,
    description   TEXT,
    json_schema   JSONB,
    enabled       BOOLEAN       NOT NULL DEFAULT true,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_tool_code ON tool_registry (tool_code);

-- 7.3 飞书回调事件去重
CREATE TABLE webhook_event (
    id          BIGINT PRIMARY KEY,
    tenant_id   BIGINT        NOT NULL,
    event_id    VARCHAR(128)  NOT NULL,
    event_type  VARCHAR(64),
    payload     JSONB,
    status      VARCHAR(16)   NOT NULL DEFAULT 'RECEIVED'
                CHECK (status IN ('RECEIVED', 'PROCESSED', 'FAILED', 'DUPLICATE')),
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_webhook_event ON webhook_event (tenant_id, event_id);

-- 7.4 站内通知
CREATE TABLE notification (
    id          BIGINT PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL,
    user_id     BIGINT       NOT NULL,
    type        VARCHAR(32),
    title       VARCHAR(256),
    content     TEXT,
    read_status VARCHAR(8)   NOT NULL DEFAULT 'UNREAD'
                CHECK (read_status IN ('UNREAD', 'READ')),
    source_ref  JSONB,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ
);
CREATE INDEX idx_notification_user ON notification (user_id, read_status, created_at DESC) WHERE deleted_at IS NULL;

-- 7.5 导出任务
CREATE TABLE export_task (
    id          BIGINT PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL,
    user_id     BIGINT,
    export_type VARCHAR(32)  NOT NULL,
    params      JSONB,
    status      VARCHAR(16)  NOT NULL DEFAULT 'PENDING'
                CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    file_id     BIGINT,
    error       JSONB,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_export_tenant ON export_task (tenant_id, status, created_at DESC);

-- 7.6 审计日志（只追加）
CREATE TABLE audit_log (
    id            BIGINT PRIMARY KEY,
    tenant_id     BIGINT      NOT NULL,
    trace_id      VARCHAR(64),
    actor_type    VARCHAR(16) NOT NULL
                  CHECK (actor_type IN ('USER', 'AGENT_ON_BEHALF', 'SERVICE')),
    user_id       BIGINT,
    agent_code    VARCHAR(64),
    action        VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64),
    resource_id   BIGINT,
    task_id       BIGINT,
    params_digest VARCHAR(64),
    result_digest VARCHAR(64),
    result_code   VARCHAR(16),
    ip            VARCHAR(64),
    occurred_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON COLUMN audit_log.params_digest IS 'SHA-256 摘要，不存明文';
COMMENT ON COLUMN audit_log.actor_type IS 'Agent 代用户时 user_id 记真实发起人、agent_code 记智能体';
CREATE INDEX idx_audit_time ON audit_log (tenant_id, occurred_at DESC);
CREATE INDEX idx_audit_trace ON audit_log (trace_id);
CREATE INDEX idx_audit_task ON audit_log (task_id);
CREATE INDEX idx_audit_user ON audit_log (user_id, occurred_at DESC);

-- 审计只追加触发器
CREATE OR REPLACE FUNCTION audit_log_append_only()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only: % not allowed', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_log_no_update
    BEFORE UPDATE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_append_only();

CREATE TRIGGER trg_audit_log_no_delete
    BEFORE DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_append_only();

-- 7.7 保留策略
CREATE TABLE data_retention_policy (
    id              BIGINT PRIMARY KEY,
    tenant_id       BIGINT      NOT NULL DEFAULT 0,
    biz_type        VARCHAR(32) NOT NULL,
    retention_days  INTEGER     NOT NULL,
    action          VARCHAR(16) NOT NULL
                    CHECK (action IN ('DELETE', 'ARCHIVE')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON COLUMN data_retention_policy.tenant_id IS '0 为平台默认，租户可覆盖';
CREATE UNIQUE INDEX uk_retention ON data_retention_policy (tenant_id, biz_type);

-- 7.8 通讯录同步任务
CREATE TABLE organization_sync_job (
    id           BIGINT PRIMARY KEY,
    tenant_id    BIGINT      NOT NULL,
    sync_type    VARCHAR(16) NOT NULL CHECK (sync_type IN ('FULL', 'INCREMENTAL')),
    status       VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                 CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    total_depts  INTEGER,
    total_users  INTEGER,
    error_message TEXT,
    started_at   TIMESTAMPTZ,
    finished_at  TIMESTAMPTZ,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_org_sync_tenant ON organization_sync_job (tenant_id, created_at DESC);

-- ============================================================================
-- 八、模型与评测域（8 张）
-- ============================================================================

-- 8.1 模型供应商配置
CREATE TABLE model_config (
    id                BIGINT PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    provider          VARCHAR(32)  NOT NULL,
    model_name        VARCHAR(128) NOT NULL,
    capabilities      TEXT[],
    embedding_dim     INTEGER,
    base_url          VARCHAR(512),
    api_key_cipher    TEXT,
    enabled           BOOLEAN      NOT NULL DEFAULT true,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
COMMENT ON COLUMN model_config.capabilities IS 'CHAT/EMBEDDING/ASR/OCR/RERANK';
COMMENT ON COLUMN model_config.embedding_dim IS '向量模型输出维度';
COMMENT ON COLUMN model_config.api_key_cipher IS '密文，接口只回掩码 sk-****xxxx';
CREATE INDEX idx_model_config_tenant ON model_config (tenant_id, provider) WHERE deleted_at IS NULL;

-- 8.2 场景路由
CREATE TABLE model_route (
    id                   BIGINT PRIMARY KEY,
    tenant_id            BIGINT       NOT NULL,
    scene                VARCHAR(64)  NOT NULL,
    primary_model_id     BIGINT,
    fallback_model_id    BIGINT,
    monthly_budget_cent  BIGINT       NOT NULL DEFAULT 0,
    daily_token_limit    BIGINT       NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);
COMMENT ON COLUMN model_route.monthly_budget_cent IS '单位分';
COMMENT ON COLUMN model_route.daily_token_limit IS '0 表示不限';
CREATE UNIQUE INDEX uk_model_route ON model_route (tenant_id, scene);

-- 8.3 Prompt 主记录
CREATE TABLE prompt (
    id             BIGINT PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL,
    code           VARCHAR(64)  NOT NULL,
    name           VARCHAR(256) NOT NULL,
    description    TEXT,
    active_version INTEGER      NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at     TIMESTAMPTZ
);
COMMENT ON COLUMN prompt.active_version IS '0 表示未发布';
CREATE UNIQUE INDEX uk_prompt_code ON prompt (tenant_id, code) WHERE deleted_at IS NULL;

-- 8.4 Prompt 版本
CREATE TABLE prompt_version (
    id           BIGINT PRIMARY KEY,
    tenant_id    BIGINT       NOT NULL,
    prompt_id    BIGINT       NOT NULL,
    version      INTEGER      NOT NULL,
    content      TEXT,
    status       VARCHAR(16)  NOT NULL DEFAULT 'DRAFT'
                 CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    passed_flag  BOOLEAN,
    eval_run_id  BIGINT,
    created_by   BIGINT,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_prompt_version ON prompt_version (prompt_id, version);
COMMENT ON COLUMN prompt_version.passed_flag IS '发布时校验 eval_run 通过';

-- 8.5 模型调用流水
CREATE TABLE model_call_log (
    id            BIGINT PRIMARY KEY,
    tenant_id     BIGINT        NOT NULL,
    task_id       BIGINT,
    message_id    BIGINT,
    model_id      BIGINT,
    capability    VARCHAR(16),
    prompt_tokens INTEGER,
    completion_tokens INTEGER,
    cost_cent     NUMERIC(16,4) NOT NULL DEFAULT 0,
    elapsed_ms    INTEGER,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
COMMENT ON COLUMN model_call_log.cost_cent IS '支持不足 1 分的精度';
CREATE INDEX idx_model_call_tenant ON model_call_log (tenant_id, created_at DESC);
CREATE INDEX idx_model_call_task ON model_call_log (task_id);

-- 8.6 评测集
CREATE TABLE eval_set (
    id          BIGINT PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL,
    name        VARCHAR(256) NOT NULL,
    description TEXT,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ
);
CREATE INDEX idx_eval_set_tenant ON eval_set (tenant_id) WHERE deleted_at IS NULL;

-- 8.7 评测题目
CREATE TABLE eval_item (
    id              BIGINT PRIMARY KEY,
    tenant_id       BIGINT      NOT NULL,
    eval_set_id     BIGINT      NOT NULL,
    seq             INTEGER     NOT NULL,
    question        TEXT        NOT NULL,
    reference_answer TEXT,
    expected_tags   JSONB,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_eval_item_set ON eval_item (eval_set_id, seq);

-- 8.8 评测运行
CREATE TABLE eval_run (
    id            BIGINT PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL,
    eval_set_id   BIGINT       NOT NULL,
    status        VARCHAR(16)  NOT NULL DEFAULT 'PENDING'
                  CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    metrics       JSONB,
    failed_items  JSONB,
    created_by    BIGINT,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at   TIMESTAMPTZ
);
COMMENT ON COLUMN eval_run.metrics IS '指标结果';
COMMENT ON COLUMN eval_run.failed_items IS '失败样例';
CREATE INDEX idx_eval_run_set ON eval_run (eval_set_id, created_at DESC);

-- ============================================================================
-- 结束
-- 合计 47 张表：
--   租户身份 7 + 文件知识 7 + 对话 3 + 编排确认 5 + 会议 5
--   + 日程待办 4 + 集成系统 8 + 模型评测 8 = 47
-- ============================================================================
