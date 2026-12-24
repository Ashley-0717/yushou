-- =============================================================================
-- 御助手——企业智能办公协同 Agent 平台
-- V1__init_schema.sql  数据库初始化脚本（PostgreSQL 16 + pgvector 1.0）
-- 约定：
--   1. 单库 yushou、单 schema public；所有业务表带 tenant_id（平台级字典表除外）
--   2. 不使用物理外键与级联，关联完整性由应用层保证（阿里 Java 开发手册·索引规约）
--   3. 主键 BIGINT：应用层雪花 ID（接口以 String 返回）；仅日志/事件类使用 BIGSERIAL
--   4. 时间 TIMESTAMPTZ；金额单位：分（cost_cent NUMERIC(16,4) 保留单次调用精度）
--   5. 业务删除用 deleted_at 逻辑删除；audit_log 只追加（触发器禁止 UPDATE/DELETE）
--   6. 枚举以 VARCHAR + CHECK 约束落地，取值与《07_接口设计文档》附录 A 一致
-- =============================================================================
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- =============================================================================
-- 一、租户与身份（B1）
-- =============================================================================

CREATE TABLE tenant (
    id                BIGINT       PRIMARY KEY,
    name              VARCHAR(128) NOT NULL,
    status            VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
    feishu_tenant_key VARCHAR(128) NOT NULL,
    contact_name      VARCHAR(64)  NOT NULL DEFAULT '',
    contact_email     VARCHAR(128) NOT NULL DEFAULT '',
    version           INTEGER      NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_tenant_feishu_key UNIQUE (feishu_tenant_key)
);
COMMENT ON TABLE tenant IS '租户：绑定一个飞书企业（feishu_tenant_key）';

CREATE TABLE department (
    id          BIGINT       PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL,
    parent_id   BIGINT,
    name        VARCHAR(128) NOT NULL,
    sort_no     INTEGER      NOT NULL DEFAULT 0,
    leader_id   BIGINT,
    leader_name VARCHAR(64)  NOT NULL DEFAULT '',
    external_id VARCHAR(128),
    path        VARCHAR(512) NOT NULL DEFAULT '',
    depth       SMALLINT     NOT NULL DEFAULT 0,
    status      VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_dept_external ON department (tenant_id, external_id) WHERE external_id IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX idx_dept_tenant_parent ON department (tenant_id, parent_id);
COMMENT ON TABLE department IS '部门：由飞书通讯录同步，path 为祖先链（如 /1/5/12/）用于子树查询';

CREATE TABLE app_user (
    id                   BIGINT       PRIMARY KEY,
    tenant_id            BIGINT       NOT NULL,
    dept_id              BIGINT,
    name                 VARCHAR(64)  NOT NULL,
    email                VARCHAR(128) NOT NULL DEFAULT '',
    mobile_cipher        VARCHAR(512) NOT NULL DEFAULT '',
    avatar_url           VARCHAR(512) NOT NULL DEFAULT '',
    status               VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED', 'LEFT')),
    session_version      INTEGER      NOT NULL DEFAULT 0,
    language             VARCHAR(10)  NOT NULL DEFAULT 'zh-CN',
    time_zone            VARCHAR(40)  NOT NULL DEFAULT 'Asia/Shanghai',
    notification_channels JSONB       NOT NULL DEFAULT '{"inApp":true,"feishuIm":true,"email":false}'::jsonb,
    quiet_hours          JSONB        NOT NULL DEFAULT '{"enabled":false,"start":"22:00","end":"08:00"}'::jsonb,
    default_template_ids JSONB        NOT NULL DEFAULT '{}'::jsonb,
    last_login_at        TIMESTAMPTZ,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at           TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_user_email ON app_user (tenant_id, email) WHERE email <> '' AND deleted_at IS NULL;
CREATE INDEX idx_user_tenant_dept ON app_user (tenant_id, dept_id);
CREATE INDEX idx_user_tenant_status ON app_user (tenant_id, status);
COMMENT ON TABLE app_user IS '用户：含个人偏好列（5.6/5.7）；mobile 加密存储；session_version 用于踢下线';

CREATE TABLE user_identity (
    id                   BIGINT       PRIMARY KEY,
    tenant_id            BIGINT       NOT NULL,
    user_id              BIGINT       NOT NULL,
    provider             VARCHAR(16)  NOT NULL DEFAULT 'FEISHU',
    open_id              VARCHAR(128) NOT NULL,
    union_id             VARCHAR(128) NOT NULL DEFAULT '',
    access_token_cipher  TEXT,
    refresh_token_cipher TEXT,
    token_expires_at     TIMESTAMPTZ,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_identity_open UNIQUE (tenant_id, provider, open_id)
);
CREATE UNIQUE INDEX uk_identity_union ON user_identity (tenant_id, provider, union_id) WHERE union_id <> '';
CREATE INDEX idx_identity_user ON user_identity (tenant_id, user_id);
COMMENT ON TABLE user_identity IS '第三方身份绑定：飞书 open_id/union_id 与 OAuth 令牌密文（用户态 OBO 调用用）';

CREATE TABLE permission (
    code        VARCHAR(64)  PRIMARY KEY,
    module      VARCHAR(32)  NOT NULL,
    module_name VARCHAR(64)  NOT NULL,
    name        VARCHAR(64)  NOT NULL,
    description VARCHAR(255) NOT NULL DEFAULT '',
    sort_no     INTEGER      NOT NULL DEFAULT 0
);
COMMENT ON TABLE permission IS '权限目录（平台级字典，随迁移初始化；不租户隔离）';

CREATE TABLE role (
    id               BIGINT       PRIMARY KEY,
    tenant_id        BIGINT       NOT NULL,
    code             VARCHAR(32)  NOT NULL,
    name             VARCHAR(64)  NOT NULL,
    description      VARCHAR(255) NOT NULL DEFAULT '',
    system_flag      BOOLEAN      NOT NULL DEFAULT FALSE,
    data_scope       VARCHAR(16)  NOT NULL DEFAULT 'SELF' CHECK (data_scope IN ('SELF', 'DEPT', 'CUSTOM_DEPT', 'ALL')),
    permission_codes JSONB        NOT NULL DEFAULT '[]'::jsonb,
    dept_ids         JSONB        NOT NULL DEFAULT '[]'::jsonb,
    version          INTEGER      NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at       TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_role_code ON role (tenant_id, code) WHERE deleted_at IS NULL;
COMMENT ON TABLE role IS '角色：permission_codes 权限码数组；dept_ids 仅在 data_scope=CUSTOM_DEPT 时有效';

CREATE TABLE user_role (
    tenant_id  BIGINT      NOT NULL,
    user_id    BIGINT      NOT NULL,
    role_id    BIGINT      NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, role_id)
);
CREATE INDEX idx_user_role_role ON user_role (tenant_id, role_id);
COMMENT ON TABLE user_role IS '用户-角色关联';

-- =============================================================================
-- 二、文件与对象存储（B1）
-- =============================================================================

CREATE TABLE file_object (
    id          BIGINT       PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL,
    uploader_id BIGINT       NOT NULL,
    biz_type    VARCHAR(24)  NOT NULL CHECK (biz_type IN ('MEETING_AUDIO', 'ATTACHMENT', 'IMAGE', 'DOCUMENT', 'EXPORT')),
    name        VARCHAR(255) NOT NULL,
    mime_type   VARCHAR(128) NOT NULL DEFAULT '',
    size_bytes  BIGINT       NOT NULL CHECK (size_bytes >= 0),
    sha256      CHAR(64)     NOT NULL,
    bucket      VARCHAR(64)  NOT NULL DEFAULT 'yushou-prod',
    object_key  VARCHAR(512) NOT NULL,
    status      VARCHAR(16)  NOT NULL DEFAULT 'AVAILABLE' CHECK (status IN ('AVAILABLE', 'REJECTED')),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ
);
CREATE INDEX idx_file_tenant_sha ON file_object (tenant_id, sha256);
CREATE INDEX idx_file_tenant_uploader ON file_object (tenant_id, uploader_id, created_at DESC);
COMMENT ON TABLE file_object IS '文件元数据：实际内容在 MinIO；object_key 形如 {tenantId}/{yyyyMM}/{fileId}/original.ext';

-- =============================================================================
-- 三、知识库、文档与切片（B2）
-- =============================================================================

CREATE TABLE knowledge_base (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    name              VARCHAR(64)  NOT NULL,
    description       VARCHAR(500) NOT NULL DEFAULT '',
    acl_scope         VARCHAR(8)   NOT NULL DEFAULT 'ALL' CHECK (acl_scope IN ('ALL', 'DEPT', 'ROLE', 'USER')),
    sensitivity_level VARCHAR(2)   NOT NULL CHECK (sensitivity_level IN ('L1', 'L2', 'L3')),
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    owner_id          BIGINT       NOT NULL,
    owner_name        VARCHAR(64)  NOT NULL DEFAULT '',
    embedding_model   VARCHAR(64)  NOT NULL DEFAULT 'text-embedding-v4',
    embedding_dim     SMALLINT     NOT NULL DEFAULT 1024,
    index_status      VARCHAR(16)  NOT NULL DEFAULT 'READY' CHECK (index_status IN ('READY', 'INDEXING', 'REBUILDING', 'FAILED')),
    index_version     INTEGER      NOT NULL DEFAULT 0,
    document_count    INTEGER      NOT NULL DEFAULT 0,
    chunk_count       INTEGER      NOT NULL DEFAULT 0,
    last_indexed_at   TIMESTAMPTZ,
    failed_reason     VARCHAR(500) NOT NULL DEFAULT '',
    version           INTEGER      NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
CREATE INDEX idx_kb_tenant ON knowledge_base (tenant_id, updated_at DESC);
CREATE INDEX idx_kb_owner ON knowledge_base (tenant_id, owner_id);
COMMENT ON TABLE knowledge_base IS '知识库：acl_scope=ALL 时全员可见，其余按 knowledge_base_acl 行过滤；L4 不允许入库';

CREATE TABLE knowledge_base_acl (
    tenant_id    BIGINT      NOT NULL,
    kb_id        BIGINT      NOT NULL,
    subject_type VARCHAR(8)  NOT NULL CHECK (subject_type IN ('DEPT', 'ROLE', 'USER')),
    subject_key  VARCHAR(64) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (kb_id, subject_type, subject_key)
);
CREATE INDEX idx_kb_acl_subject ON knowledge_base_acl (tenant_id, subject_type, subject_key);
COMMENT ON TABLE knowledge_base_acl IS '知识库 ACL 明细：subject_key 为部门 ID / 角色 code / 用户 ID 字符串';

CREATE TABLE document (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    file_id           BIGINT       NOT NULL,
    name              VARCHAR(255) NOT NULL,
    file_type         VARCHAR(16)  NOT NULL CHECK (file_type IN ('DOC', 'DOCX', 'PDF', 'PPT', 'PPTX', 'XLS', 'XLSX', 'TXT', 'MD', 'IMAGE')),
    size_bytes        BIGINT       NOT NULL DEFAULT 0,
    sensitivity_level VARCHAR(2)   NOT NULL CHECK (sensitivity_level IN ('L1', 'L2', 'L3')),
    parse_status      VARCHAR(16)  NOT NULL DEFAULT 'PARSING' CHECK (parse_status IN ('PARSING', 'PARSED', 'FAILED')),
    parse_error       JSONB        NOT NULL DEFAULT '{}'::jsonb,
    parse_task_id     BIGINT,
    parser_version    VARCHAR(32)  NOT NULL DEFAULT '',
    ocr_used          BOOLEAN      NOT NULL DEFAULT FALSE,
    page_count        INTEGER      NOT NULL DEFAULT 0,
    parse_blocks      JSONB        NOT NULL DEFAULT '[]'::jsonb,
    parse_warnings    JSONB        NOT NULL DEFAULT '[]'::jsonb,
    parse_elapsed_ms  BIGINT       NOT NULL DEFAULT 0,
    parsed_at         TIMESTAMPTZ,
    index_status      VARCHAR(16)  NOT NULL DEFAULT 'NOT_INDEXED' CHECK (index_status IN ('NOT_INDEXED', 'INDEXING', 'INDEXED', 'FAILED', 'REMOVING')),
    chunk_count       INTEGER      NOT NULL DEFAULT 0,
    effective_date    DATE,
    owner_id          BIGINT       NOT NULL,
    owner_name        VARCHAR(64)  NOT NULL DEFAULT '',
    version           INTEGER      NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
CREATE INDEX idx_doc_tenant_owner ON document (tenant_id, owner_id, created_at DESC);
CREATE INDEX idx_doc_tenant_parse ON document (tenant_id, parse_status);
COMMENT ON TABLE document IS '文档：parse_blocks 存解析结构块（TITLE/PARAGRAPH/TABLE/IMAGE/LIST，含页码与置信度）';

CREATE TABLE knowledge_base_document (
    tenant_id    BIGINT      NOT NULL,
    kb_id        BIGINT      NOT NULL,
    document_id  BIGINT      NOT NULL,
    index_status VARCHAR(16) NOT NULL DEFAULT 'NOT_INDEXED' CHECK (index_status IN ('NOT_INDEXED', 'INDEXING', 'INDEXED', 'FAILED', 'REMOVING')),
    chunk_count  INTEGER     NOT NULL DEFAULT 0,
    added_by     BIGINT      NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (kb_id, document_id)
);
CREATE INDEX idx_kbd_document ON knowledge_base_document (tenant_id, document_id);
COMMENT ON TABLE knowledge_base_document IS '知识库-文档关联；切片按知识库形成（见 document_chunk.kb_id）';

CREATE TABLE document_chunk (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    kb_id             BIGINT       NOT NULL,
    document_id       BIGINT       NOT NULL,
    index_version     INTEGER      NOT NULL DEFAULT 0,
    chunk_index       INTEGER      NOT NULL,
    content           TEXT         NOT NULL,
    content_hash      CHAR(64)     NOT NULL,
    page_no           INTEGER      NOT NULL DEFAULT 0,
    section_path      VARCHAR(512) NOT NULL DEFAULT '',
    block_type        VARCHAR(16)  NOT NULL DEFAULT 'PARAGRAPH',
    token_count       INTEGER      NOT NULL DEFAULT 0,
    sensitivity_level VARCHAR(2)   NOT NULL CHECK (sensitivity_level IN ('L1', 'L2', 'L3')),
    effective_date    DATE,
    embedding         vector(1024) NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_chunk_doc_seq ON document_chunk (kb_id, document_id, index_version, chunk_index);
CREATE INDEX idx_chunk_kb_version ON document_chunk (kb_id, index_version);
CREATE INDEX idx_chunk_document ON document_chunk (document_id);
CREATE INDEX idx_chunk_embedding_hnsw ON document_chunk USING hnsw (embedding vector_cosine_ops);
CREATE INDEX idx_chunk_content_trgm ON document_chunk USING gin (content gin_trgm_ops);
COMMENT ON TABLE document_chunk IS '文档切片与向量（text-embedding-v4，1024 维）；重建索引写新 index_version，完成后原子切换';

CREATE TABLE knowledge_base_reindex_job (
    id                 BIGINT       PRIMARY KEY,
    tenant_id          BIGINT       NOT NULL,
    kb_id              BIGINT       NOT NULL,
    reason             VARCHAR(200) NOT NULL DEFAULT '',
    status             VARCHAR(12)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    from_index_version INTEGER      NOT NULL DEFAULT 0,
    to_index_version   INTEGER      NOT NULL DEFAULT 0,
    total_docs         INTEGER      NOT NULL DEFAULT 0,
    processed_docs     INTEGER      NOT NULL DEFAULT 0,
    error_message      VARCHAR(500) NOT NULL DEFAULT '',
    created_by         BIGINT       NOT NULL,
    started_at         TIMESTAMPTZ,
    finished_at        TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_kb_reindex_kb ON knowledge_base_reindex_job (tenant_id, kb_id, created_at DESC);
COMMENT ON TABLE knowledge_base_reindex_job IS '知识库重建索引任务';

-- =============================================================================
-- 四、对话与消息（B2）
-- =============================================================================

CREATE TABLE conversation (
    id                   BIGINT       PRIMARY KEY,
    tenant_id            BIGINT       NOT NULL,
    user_id              BIGINT       NOT NULL,
    title                VARCHAR(50)  NOT NULL DEFAULT '新对话',
    primary_scene        VARCHAR(32),
    kb_ids               JSONB        NOT NULL DEFAULT '[]'::jsonb,
    message_count        INTEGER      NOT NULL DEFAULT 0,
    last_message_preview VARCHAR(100) NOT NULL DEFAULT '',
    last_message_at      TIMESTAMPTZ,
    version              INTEGER      NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at           TIMESTAMPTZ
);
CREATE INDEX idx_conv_tenant_user ON conversation (tenant_id, user_id, updated_at DESC);
COMMENT ON TABLE conversation IS '会话：仅本人可见；kb_ids 为会话级知识库范围';

CREATE TABLE conversation_message (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    conversation_id   BIGINT       NOT NULL,
    user_id           BIGINT       NOT NULL,
    role              VARCHAR(12)  NOT NULL CHECK (role IN ('USER', 'ASSISTANT')),
    status            VARCHAR(12)  NOT NULL DEFAULT 'COMPLETED' CHECK (status IN ('COMPLETED', 'GENERATING', 'FAILED')),
    content           TEXT         NOT NULL DEFAULT '',
    task_id           BIGINT,
    citations         JSONB        NOT NULL DEFAULT '[]'::jsonb,
    attachments       JSONB        NOT NULL DEFAULT '[]'::jsonb,
    feedback_id       BIGINT,
    finish_reason     VARCHAR(12)  NOT NULL DEFAULT '',
    error             JSONB        NOT NULL DEFAULT '{}'::jsonb,
    elapsed_ms        BIGINT       NOT NULL DEFAULT 0,
    model_name        VARCHAR(64)  NOT NULL DEFAULT '',
    prompt_tokens     INTEGER      NOT NULL DEFAULT 0,
    completion_tokens INTEGER      NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_msg_conv_time ON conversation_message (conversation_id, created_at DESC);
CREATE INDEX idx_msg_task ON conversation_message (task_id);
COMMENT ON TABLE conversation_message IS '对话消息：citations 为知识问答引用（index/documentId/chunkId/pageNo/sectionPath/quote）';

CREATE TABLE message_feedback (
    id              BIGINT       PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL,
    conversation_id BIGINT       NOT NULL,
    message_id      BIGINT       NOT NULL,
    user_id         BIGINT       NOT NULL,
    feedback_type   VARCHAR(12)  NOT NULL CHECK (feedback_type IN ('LIKE', 'DISLIKE', 'CORRECTION')),
    reason_code     VARCHAR(24)  NOT NULL DEFAULT '',
    content         VARCHAR(500) NOT NULL DEFAULT '',
    expected_answer VARCHAR(1000) NOT NULL DEFAULT '',
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_feedback_message ON message_feedback (message_id, created_at DESC);
CREATE INDEX idx_feedback_tenant ON message_feedback (tenant_id, created_at DESC);
COMMENT ON TABLE message_feedback IS '回答反馈（历史全量保留，用于评测集回流；message.feedback_id 指向最新一条）';

-- =============================================================================
-- 五、任务编排与确认（B2）
-- =============================================================================

CREATE TABLE task (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    user_id           BIGINT       NOT NULL,
    scene             VARCHAR(32)  NOT NULL,
    title             VARCHAR(128) NOT NULL DEFAULT '',
    status            VARCHAR(20)  NOT NULL DEFAULT 'CREATED' CHECK (status IN ('CREATED', 'PLANNING', 'RUNNING', 'WAITING_CONFIRM', 'PAUSED', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    conversation_id   BIGINT,
    source_message_id BIGINT,
    input             JSONB        NOT NULL DEFAULT '{}'::jsonb,
    result_summary    TEXT         NOT NULL DEFAULT '',
    output_refs       JSONB        NOT NULL DEFAULT '{}'::jsonb,
    error             JSONB        NOT NULL DEFAULT '{}'::jsonb,
    agent_codes       JSONB        NOT NULL DEFAULT '[]'::jsonb,
    progress          SMALLINT     NOT NULL DEFAULT 0 CHECK (progress BETWEEN 0 AND 100),
    current_step_code VARCHAR(64)  NOT NULL DEFAULT '',
    taken_over_flag   BOOLEAN      NOT NULL DEFAULT FALSE,
    taken_over_by     BIGINT,
    taken_over_by_name VARCHAR(64) NOT NULL DEFAULT '',
    taken_over_at     TIMESTAMPTZ,
    elapsed_ms        BIGINT       NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at       TIMESTAMPTZ
);
CREATE INDEX idx_task_tenant_user ON task (tenant_id, user_id, created_at DESC);
CREATE INDEX idx_task_tenant_status ON task (tenant_id, status, updated_at DESC);
CREATE INDEX idx_task_conversation ON task (conversation_id, created_at DESC);
COMMENT ON TABLE task IS '智能体执行任务（任务中心）：状态机 CREATED→PLANNING→RUNNING→WAITING_CONFIRM→终态';

CREATE TABLE task_step (
    id              BIGINT       PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL,
    task_id         BIGINT       NOT NULL,
    step_code       VARCHAR(64)  NOT NULL,
    step_name       VARCHAR(64)  NOT NULL DEFAULT '',
    seq             INTEGER      NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'RUNNING', 'WAITING_CONFIRM', 'SUCCEEDED', 'FAILED', 'SKIPPED', 'CANCELLED')),
    agent_code      VARCHAR(32)  NOT NULL DEFAULT '',
    confirmation_id BIGINT,
    tool_names      JSONB        NOT NULL DEFAULT '[]'::jsonb,
    input_summary   VARCHAR(500) NOT NULL DEFAULT '',
    output_summary  VARCHAR(500) NOT NULL DEFAULT '',
    error_code      VARCHAR(16)  NOT NULL DEFAULT '',
    error_message   VARCHAR(500) NOT NULL DEFAULT '',
    started_at      TIMESTAMPTZ,
    finished_at     TIMESTAMPTZ,
    elapsed_ms      BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_task_step_seq UNIQUE (task_id, seq)
);
CREATE INDEX idx_step_tenant_task ON task_step (tenant_id, task_id);
COMMENT ON TABLE task_step IS '任务步骤：摘要字段脱敏且不超过 500 字';

CREATE TABLE task_event (
    id         BIGSERIAL   PRIMARY KEY,
    tenant_id  BIGINT      NOT NULL,
    task_id    BIGINT      NOT NULL,
    event_type VARCHAR(48) NOT NULL,
    payload    JSONB       NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_task_event_task ON task_event (task_id, id);
COMMENT ON TABLE task_event IS '任务事件流（SSE 重放与时间线）：id 单调递增，可作为 Last-Event-ID';

CREATE TABLE confirmation (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    confirmation_type VARCHAR(32)  NOT NULL CHECK (confirmation_type IN ('CALENDAR_CREATE', 'CALENDAR_UPDATE', 'CALENDAR_DELETE', 'WORK_ITEM_SYNC', 'MINUTES_DISTRIBUTE', 'MESSAGE_SEND', 'DOCUMENT_DELETE', 'APPROVAL_SUBMIT')),
    task_id           BIGINT,
    step_id           BIGINT,
    requested_by      BIGINT       NOT NULL,
    title             VARCHAR(128) NOT NULL,
    summary           VARCHAR(300) NOT NULL DEFAULT '',
    payload           JSONB        NOT NULL DEFAULT '{}'::jsonb,
    risk_level        VARCHAR(8)   NOT NULL DEFAULT 'MEDIUM' CHECK (risk_level IN ('LOW', 'MEDIUM', 'HIGH')),
    status            VARCHAR(12)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'EXECUTING', 'EXECUTED', 'REJECTED', 'FAILED', 'EXPIRED', 'CANCELLED')),
    version           INTEGER      NOT NULL DEFAULT 0,
    expires_at        TIMESTAMPTZ  NOT NULL,
    decision          JSONB        NOT NULL DEFAULT '{}'::jsonb,
    execution_result  JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_confirm_tenant_status ON confirmation (tenant_id, status, expires_at);
CREATE INDEX idx_confirm_task ON confirmation (task_id);
COMMENT ON TABLE confirmation IS '人工确认单：所有对外写操作先落此表，确认后由执行器幂等执行；APPROVAL_SUBMIT 为 V1.1 预留';

CREATE TABLE idempotency_record (
    id             BIGSERIAL    PRIMARY KEY,
    tenant_id      BIGINT,
    user_id        BIGINT,
    method         VARCHAR(8)   NOT NULL,
    path           VARCHAR(255) NOT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash   CHAR(64)     NOT NULL,
    status         VARCHAR(12)  NOT NULL DEFAULT 'PROCESSING' CHECK (status IN ('PROCESSING', 'SUCCEEDED', 'FAILED')),
    response_code  INTEGER,
    response_body  JSONB,
    expires_at     TIMESTAMPTZ  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_idem UNIQUE (tenant_id, method, path, idempotency_key)
);
CREATE INDEX idx_idem_expires ON idempotency_record (expires_at);
COMMENT ON TABLE idempotency_record IS '写接口幂等记录（24h 过期，定时清理）；同 key 不同请求体返回幂等冲突错误码';

-- =============================================================================
-- 六、会议纪要（B3）
-- =============================================================================

CREATE TABLE meeting (
    id                 BIGINT       PRIMARY KEY,
    tenant_id          BIGINT       NOT NULL,
    creator_id         BIGINT       NOT NULL,
    title              VARCHAR(100) NOT NULL,
    start_time         TIMESTAMPTZ  NOT NULL,
    end_time           TIMESTAMPTZ,
    location           VARCHAR(200) NOT NULL DEFAULT '',
    agenda             VARCHAR(1000) NOT NULL DEFAULT '',
    participants       JSONB        NOT NULL DEFAULT '[]'::jsonb,
    participant_count  INTEGER      NOT NULL DEFAULT 0,
    host_id            BIGINT,
    host_name          VARCHAR(64)  NOT NULL DEFAULT '',
    template_id        BIGINT,
    related_schedule_id BIGINT,
    calendar_event_id  VARCHAR(128) NOT NULL DEFAULT '',
    status             VARCHAR(24)  NOT NULL DEFAULT 'CREATED' CHECK (status IN ('CREATED', 'TRANSCRIBING', 'TRANSCRIBED', 'MINUTES_GENERATING', 'MINUTES_READY', 'FAILED')),
    failed_reason      JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at         TIMESTAMPTZ
);
CREATE INDEX idx_meeting_tenant_creator ON meeting (tenant_id, creator_id, start_time DESC);
CREATE INDEX idx_meeting_tenant_status ON meeting (tenant_id, status);
COMMENT ON TABLE meeting IS '会议：participants=[{participantId,userId?,name,email,attendeeType}]';

CREATE TABLE meeting_transcription (
    id            BIGINT       PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL,
    meeting_id    BIGINT       NOT NULL,
    source        VARCHAR(20)  NOT NULL CHECK (source IN ('UPLOAD', 'FEISHU_MINUTES')),
    file_id       BIGINT,
    minutes_token VARCHAR(256) NOT NULL DEFAULT '',
    language      VARCHAR(10)  NOT NULL DEFAULT 'auto',
    hot_words     JSONB        NOT NULL DEFAULT '[]'::jsonb,
    status        VARCHAR(16)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED')),
    progress      SMALLINT     NOT NULL DEFAULT 0 CHECK (progress BETWEEN 0 AND 100),
    duration_ms   BIGINT       NOT NULL DEFAULT 0,
    speakers      JSONB        NOT NULL DEFAULT '[]'::jsonb,
    failed_reason JSONB        NOT NULL DEFAULT '{}'::jsonb,
    task_id       BIGINT,
    created_by    BIGINT       NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_trans_meeting ON meeting_transcription (meeting_id, created_at DESC);
COMMENT ON TABLE meeting_transcription IS '会议转写记录：重新转写产生新记录，旧记录归档保留';

CREATE TABLE transcript_segment (
    id              BIGINT       PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL,
    transcription_id BIGINT      NOT NULL,
    seq             INTEGER      NOT NULL,
    start_ms        BIGINT       NOT NULL DEFAULT 0,
    end_ms          BIGINT       NOT NULL DEFAULT 0,
    speaker_id      VARCHAR(32)  NOT NULL DEFAULT '',
    speaker_name    VARCHAR(64)  NOT NULL DEFAULT '',
    text            TEXT         NOT NULL DEFAULT '',
    confidence      NUMERIC(5,4),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_segment_seq UNIQUE (transcription_id, seq)
);
CREATE INDEX idx_segment_trans ON transcript_segment (tenant_id, transcription_id, seq);
COMMENT ON TABLE transcript_segment IS '转写分段：校正发言人时更新 speaker_name';

CREATE TABLE meeting_minute (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    meeting_id        BIGINT       NOT NULL,
    status            VARCHAR(12)  NOT NULL DEFAULT 'GENERATING' CHECK (status IN ('GENERATING', 'DRAFT', 'CONFIRMED')),
    version           INTEGER      NOT NULL DEFAULT 0,
    template_id       BIGINT,
    summary           TEXT         NOT NULL DEFAULT '',
    key_points        JSONB        NOT NULL DEFAULT '[]'::jsonb,
    resolutions       JSONB        NOT NULL DEFAULT '[]'::jsonb,
    action_items      JSONB        NOT NULL DEFAULT '[]'::jsonb,
    confirmed_by      BIGINT,
    confirmed_by_name VARCHAR(64)  NOT NULL DEFAULT '',
    confirmed_at      TIMESTAMPTZ,
    last_generated_at TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_minute_meeting UNIQUE (meeting_id)
);
COMMENT ON TABLE meeting_minute IS '会议当前纪要（每会议一行，version 为当前版本号）；历史版本见 meeting_minute_version';

CREATE TABLE meeting_minute_version (
    id            BIGINT       PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL,
    minute_id     BIGINT       NOT NULL,
    meeting_id    BIGINT       NOT NULL,
    version       INTEGER      NOT NULL,
    summary       TEXT         NOT NULL DEFAULT '',
    key_points    JSONB        NOT NULL DEFAULT '[]'::jsonb,
    resolutions   JSONB        NOT NULL DEFAULT '[]'::jsonb,
    action_items  JSONB        NOT NULL DEFAULT '[]'::jsonb,
    change_type   VARCHAR(16)  NOT NULL CHECK (change_type IN ('AI_GENERATED', 'MANUAL_EDIT')),
    created_by    BIGINT       NOT NULL,
    created_by_name VARCHAR(64) NOT NULL DEFAULT '',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_minute_version UNIQUE (meeting_id, version)
);
COMMENT ON TABLE meeting_minute_version IS '纪要版本快照（AI 生成/人工编辑均留版本）';

-- =============================================================================
-- 七、日程与待办（B3）
-- =============================================================================

CREATE TABLE schedule_draft (
    id               BIGINT       PRIMARY KEY,
    tenant_id        BIGINT       NOT NULL,
    user_id          BIGINT       NOT NULL,
    source           VARCHAR(20)  NOT NULL DEFAULT 'STRUCTURED' CHECK (source IN ('NATURAL_LANGUAGE', 'STRUCTURED')),
    raw_text         VARCHAR(500) NOT NULL DEFAULT '',
    time_zone        VARCHAR(40)  NOT NULL DEFAULT 'Asia/Shanghai',
    title            VARCHAR(100) NOT NULL DEFAULT '',
    start_time       TIMESTAMPTZ,
    end_time         TIMESTAMPTZ,
    location         VARCHAR(200) NOT NULL DEFAULT '',
    room_id          VARCHAR(64)  NOT NULL DEFAULT '',
    room_name        VARCHAR(100) NOT NULL DEFAULT '',
    attendees        JSONB        NOT NULL DEFAULT '[]'::jsonb,
    reminder_minutes JSONB        NOT NULL DEFAULT '[]'::jsonb,
    conflicts        JSONB        NOT NULL DEFAULT '[]'::jsonb,
    alternatives     JSONB        NOT NULL DEFAULT '[]'::jsonb,
    missing_fields   JSONB        NOT NULL DEFAULT '[]'::jsonb,
    status           VARCHAR(12)  NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'READY', 'CONFLICT')),
    version          INTEGER      NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_draft_tenant_user ON schedule_draft (tenant_id, user_id, created_at DESC);
COMMENT ON TABLE schedule_draft IS '日程草稿：冲突检测与候选时间结果存 conflicts/alternatives；确认后转 schedule';

CREATE TABLE schedule (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    organizer_id      BIGINT       NOT NULL,
    organizer_name    VARCHAR(64)  NOT NULL DEFAULT '',
    title             VARCHAR(100) NOT NULL,
    start_time        TIMESTAMPTZ  NOT NULL,
    end_time          TIMESTAMPTZ  NOT NULL,
    location          VARCHAR(200) NOT NULL DEFAULT '',
    room_id           VARCHAR(64)  NOT NULL DEFAULT '',
    room_name         VARCHAR(100) NOT NULL DEFAULT '',
    attendees         JSONB        NOT NULL DEFAULT '[]'::jsonb,
    reminder_minutes  JSONB        NOT NULL DEFAULT '[]'::jsonb,
    source            VARCHAR(12)  NOT NULL DEFAULT 'PLATFORM' CHECK (source IN ('PLATFORM', 'FEISHU')),
    external_event_id VARCHAR(128) NOT NULL DEFAULT '',
    sync_status       VARCHAR(20)  NOT NULL DEFAULT 'PENDING_CONFIRM' CHECK (sync_status IN ('PENDING_CONFIRM', 'SYNCED', 'SYNC_FAILED')),
    status            VARCHAR(12)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'CANCELLED')),
    source_draft_id   BIGINT,
    version           INTEGER      NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_schedule_external ON schedule (tenant_id, external_event_id) WHERE external_event_id <> '';
CREATE INDEX idx_schedule_organizer ON schedule (tenant_id, organizer_id, start_time DESC);
CREATE INDEX idx_schedule_time ON schedule (tenant_id, start_time, end_time) WHERE status = 'ACTIVE';
COMMENT ON TABLE schedule IS '平台日程：external_event_id 为飞书日历事件 ID；写飞书必须经确认单';

CREATE TABLE work_item (
    id               BIGINT        PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL,
    title            VARCHAR(120)  NOT NULL,
    description      VARCHAR(2000) NOT NULL DEFAULT '',
    status           VARCHAR(12)   NOT NULL DEFAULT 'TODO' CHECK (status IN ('TODO', 'DOING', 'DONE', 'CANCELLED')),
    priority         VARCHAR(8)    NOT NULL DEFAULT 'MEDIUM' CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT')),
    owner_id         BIGINT,
    owner_name       VARCHAR(64)   NOT NULL DEFAULT '',
    creator_id       BIGINT        NOT NULL,
    creator_name     VARCHAR(64)   NOT NULL DEFAULT '',
    due_time         TIMESTAMPTZ,
    source_type      VARCHAR(24)   NOT NULL DEFAULT 'MANUAL' CHECK (source_type IN ('MANUAL', 'MEETING_MINUTES', 'CONVERSATION', 'DOCUMENT', 'MESSAGE')),
    source_id        BIGINT,
    external_task_id VARCHAR(128)  NOT NULL DEFAULT '',
    sync_status      VARCHAR(20)   NOT NULL DEFAULT 'NOT_SYNCED' CHECK (sync_status IN ('NOT_SYNCED', 'PENDING_CONFIRM', 'PENDING_SYNC', 'SYNCING', 'SYNCED', 'SYNC_FAILED')),
    completed_at     TIMESTAMPTZ,
    version          INTEGER       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    deleted_at       TIMESTAMPTZ
);
CREATE INDEX idx_work_item_owner ON work_item (tenant_id, owner_id, status, due_time);
CREATE INDEX idx_work_item_creator ON work_item (tenant_id, creator_id, created_at DESC);
COMMENT ON TABLE work_item IS '业务待办（原需求“任务”）：与 task（智能体执行任务）严格区分';

CREATE TABLE work_item_comment (
    id           BIGINT        PRIMARY KEY,
    tenant_id    BIGINT        NOT NULL,
    work_item_id BIGINT        NOT NULL,
    author_id    BIGINT        NOT NULL,
    author_name  VARCHAR(64)   NOT NULL DEFAULT '',
    content      VARCHAR(1000) NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    deleted_at   TIMESTAMPTZ
);
CREATE INDEX idx_work_comment_item ON work_item_comment (work_item_id, created_at);
COMMENT ON TABLE work_item_comment IS '待办评论';

-- =============================================================================
-- 八、连接器、通知与系统表（B1/B3）
-- =============================================================================

CREATE TABLE connector (
    id                  BIGINT      PRIMARY KEY,
    tenant_id           BIGINT      NOT NULL,
    code                VARCHAR(24) NOT NULL,
    name                VARCHAR(64) NOT NULL,
    enabled             BOOLEAN     NOT NULL DEFAULT TRUE,
    config              JSONB       NOT NULL DEFAULT '{}'::jsonb,
    credential_cipher   TEXT,
    status              VARCHAR(16) NOT NULL DEFAULT 'DISABLED' CHECK (status IN ('HEALTHY', 'DEGRADED', 'DISABLED')),
    last_health_check_at TIMESTAMPTZ,
    version             INTEGER     NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_connector_code UNIQUE (tenant_id, code)
);
COMMENT ON TABLE connector IS '连接器：config 存非敏感配置（appId/baseUrl/回调地址），credential_cipher 为 AES-GCM 密文';

CREATE TABLE tool_registry (
    tool_name            VARCHAR(64) PRIMARY KEY,
    display_name         VARCHAR(64) NOT NULL,
    description          VARCHAR(255) NOT NULL DEFAULT '',
    connector_code       VARCHAR(24) NOT NULL,
    risk_level           VARCHAR(16) NOT NULL CHECK (risk_level IN ('READ', 'WRITE_SENSITIVE')),
    requires_confirmation BOOLEAN    NOT NULL DEFAULT FALSE,
    enabled              BOOLEAN     NOT NULL DEFAULT TRUE,
    input_schema         JSONB       NOT NULL DEFAULT '{}'::jsonb,
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE tool_registry IS '工具注册表（平台级字典）：MCP/连接器暴露给智能体的工具清单与 JSON Schema';

CREATE TABLE webhook_event (
    id            BIGSERIAL    PRIMARY KEY,
    event_id      VARCHAR(128) NOT NULL,
    tenant_id     BIGINT,
    event_type    VARCHAR(64)  NOT NULL DEFAULT '',
    payload       JSONB        NOT NULL DEFAULT '{}'::jsonb,
    status        VARCHAR(12)  NOT NULL DEFAULT 'RECEIVED' CHECK (status IN ('RECEIVED', 'PROCESSING', 'PROCESSED', 'FAILED', 'IGNORED')),
    retry_count   INTEGER      NOT NULL DEFAULT 0,
    error_message VARCHAR(500) NOT NULL DEFAULT '',
    received_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    processed_at  TIMESTAMPTZ,
    CONSTRAINT uk_webhook_event UNIQUE (event_id)
);
CREATE INDEX idx_webhook_status ON webhook_event (status, received_at);
COMMENT ON TABLE webhook_event IS '飞书事件回调去重与留痕：event_id 唯一，重复投递直接返回成功';

CREATE TABLE notification (
    id           BIGINT       PRIMARY KEY,
    tenant_id    BIGINT       NOT NULL,
    user_id      BIGINT       NOT NULL,
    message_type VARCHAR(24)  NOT NULL CHECK (message_type IN ('TASK_PROGRESS', 'CONFIRM_REQUIRED', 'TASK_SUCCEEDED', 'TASK_FAILED', 'REMINDER', 'SYSTEM')),
    title        VARCHAR(128) NOT NULL,
    content      VARCHAR(500) NOT NULL DEFAULT '',
    biz_type     VARCHAR(24)  NOT NULL DEFAULT '',
    biz_id       BIGINT,
    read_status  VARCHAR(8)   NOT NULL DEFAULT 'UNREAD' CHECK (read_status IN ('UNREAD', 'READ')),
    channels     JSONB        NOT NULL DEFAULT '[]'::jsonb,
    read_at      TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at   TIMESTAMPTZ
);
CREATE INDEX idx_notification_user ON notification (user_id, read_status, created_at DESC);
COMMENT ON TABLE notification IS '站内通知（接口路径 /api/messages）';

CREATE TABLE export_task (
    id          BIGINT       PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL,
    user_id     BIGINT       NOT NULL,
    source_type VARCHAR(24)  NOT NULL CHECK (source_type IN ('MEETING_MINUTES', 'TASK_RESULT', 'DOCUMENT_DRAFT', 'WORK_ITEM_BOARD', 'AUDIT_LOG')),
    source_id   BIGINT,
    format      VARCHAR(8)   NOT NULL CHECK (format IN ('DOCX', 'PDF', 'XLSX', 'CSV')),
    template_id BIGINT,
    options     JSONB        NOT NULL DEFAULT '{}'::jsonb,
    status      VARCHAR(12)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED')),
    file_id     BIGINT,
    file_name   VARCHAR(255) NOT NULL DEFAULT '',
    size_bytes  BIGINT       NOT NULL DEFAULT 0,
    error       JSONB        NOT NULL DEFAULT '{}'::jsonb,
    started_at  TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_export_user ON export_task (tenant_id, user_id, created_at DESC);
COMMENT ON TABLE export_task IS '导出任务：结果文件写入 MinIO，file_id 指向 file_object';

CREATE TABLE audit_log (
    id             BIGINT       PRIMARY KEY,
    trace_id       VARCHAR(32)  NOT NULL,
    tenant_id      BIGINT,
    task_id        BIGINT,
    user_id        BIGINT,
    user_name      VARCHAR(64)  NOT NULL DEFAULT '',
    role_codes     JSONB        NOT NULL DEFAULT '[]'::jsonb,
    actor_type     VARCHAR(20)  NOT NULL DEFAULT 'USER' CHECK (actor_type IN ('USER', 'AGENT_ON_BEHALF', 'SERVICE')),
    action         VARCHAR(64)  NOT NULL,
    resource_type  VARCHAR(32)  NOT NULL DEFAULT '',
    resource_id    VARCHAR(64)  NOT NULL DEFAULT '',
    result         VARCHAR(8)   NOT NULL DEFAULT 'SUCCESS' CHECK (result IN ('SUCCESS', 'FAILED')),
    error_code     VARCHAR(16)  NOT NULL DEFAULT '',
    error_message  VARCHAR(255) NOT NULL DEFAULT '',
    agent_code     VARCHAR(32)  NOT NULL DEFAULT '',
    tool_name      VARCHAR(64)  NOT NULL DEFAULT '',
    params_digest  CHAR(64)     NOT NULL DEFAULT '',
    result_digest  CHAR(64)     NOT NULL DEFAULT '',
    confirm_user_id BIGINT,
    confirm_at     TIMESTAMPTZ,
    client_ip      VARCHAR(45)  NOT NULL DEFAULT '',
    user_agent     VARCHAR(255) NOT NULL DEFAULT '',
    occurred_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_tenant_time ON audit_log (tenant_id, occurred_at DESC);
CREATE INDEX idx_audit_trace ON audit_log (trace_id);
CREATE INDEX idx_audit_task ON audit_log (task_id);
CREATE INDEX idx_audit_user ON audit_log (user_id, occurred_at DESC);
COMMENT ON TABLE audit_log IS '审计日志：只追加；不存提示词原文/模型原文输出/密钥（摘要与脱敏后参数）';

CREATE OR REPLACE FUNCTION forbid_audit_log_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only: % not allowed', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_log_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION forbid_audit_log_mutation();

CREATE TABLE data_retention_policy (
    id             BIGSERIAL    PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    biz_type       VARCHAR(32)  NOT NULL,
    retention_days INTEGER      NOT NULL CHECK (retention_days > 0),
    action         VARCHAR(12)  NOT NULL DEFAULT 'DELETE' CHECK (action IN ('DELETE', 'ARCHIVE', 'ANONYMIZE')),
    enabled        BOOLEAN      NOT NULL DEFAULT TRUE,
    updated_by     BIGINT,
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_retention UNIQUE (tenant_id, biz_type)
);
COMMENT ON TABLE data_retention_policy IS '保留策略（需求表 6-2）：tenant_id=0 为平台默认值，租户可覆盖';

CREATE TABLE organization_sync_job (
    id            BIGINT       PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL,
    mode          VARCHAR(16)  NOT NULL CHECK (mode IN ('INCREMENTAL', 'FULL')),
    status        VARCHAR(12)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    stats         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    error_message VARCHAR(500) NOT NULL DEFAULT '',
    created_by    BIGINT       NOT NULL,
    started_at    TIMESTAMPTZ,
    finished_at   TIMESTAMPTZ,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_org_sync_tenant ON organization_sync_job (tenant_id, created_at DESC);
COMMENT ON TABLE organization_sync_job IS '飞书通讯录同步任务（增量/全量对账）';

-- =============================================================================
-- 九、模型、Prompt 与评测（B1/B2）
-- =============================================================================

CREATE TABLE model_config (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    provider          VARCHAR(24)  NOT NULL CHECK (provider IN ('DEEPSEEK', 'QWEN', 'ZHIPU', 'PRIVATE_OPENAI_COMPAT')),
    name              VARCHAR(64)  NOT NULL,
    model_name        VARCHAR(64)  NOT NULL,
    base_url          VARCHAR(255) NOT NULL DEFAULT '',
    api_key_cipher    TEXT         NOT NULL,
    capabilities      JSONB        NOT NULL DEFAULT '[]'::jsonb,
    embedding_dim     SMALLINT,
    context_window    INTEGER      NOT NULL DEFAULT 0,
    max_output_tokens INTEGER      NOT NULL DEFAULT 0,
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    version           INTEGER      NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_model_name UNIQUE (tenant_id, name)
);
COMMENT ON TABLE model_config IS '模型供应商配置：api_key_cipher 加密入库、接口只回掩码；embedding_dim 用于向量模型（如 1024）';

CREATE TABLE model_route (
    tenant_id          BIGINT       NOT NULL,
    scene              VARCHAR(32)  NOT NULL,
    primary_model_id   BIGINT       NOT NULL,
    fallback_model_id  BIGINT,
    temperature        NUMERIC(4,2) NOT NULL DEFAULT 0.20,
    max_tokens         INTEGER      NOT NULL DEFAULT 2048,
    timeout_ms         INTEGER      NOT NULL DEFAULT 60000,
    daily_token_limit  BIGINT       NOT NULL DEFAULT 0,
    monthly_budget_cent BIGINT      NOT NULL DEFAULT 0,
    currency           CHAR(3)      NOT NULL DEFAULT 'CNY',
    enabled            BOOLEAN      NOT NULL DEFAULT TRUE,
    version            INTEGER      NOT NULL DEFAULT 0,
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, scene)
);
COMMENT ON TABLE model_route IS '场景模型路由：主模型/备模型、超时、日 Token 上限与月预算（分）';

CREATE TABLE prompt (
    id             BIGINT       PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL,
    code           VARCHAR(64)  NOT NULL,
    name           VARCHAR(64)  NOT NULL,
    scene          VARCHAR(32)  NOT NULL,
    description    VARCHAR(255) NOT NULL DEFAULT '',
    active_version INTEGER      NOT NULL DEFAULT 0,
    latest_version INTEGER      NOT NULL DEFAULT 0,
    created_by     BIGINT       NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at     TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_prompt_code ON prompt (tenant_id, code) WHERE deleted_at IS NULL;
COMMENT ON TABLE prompt IS 'Prompt 主记录：active_version=0 表示尚未发布';

CREATE TABLE prompt_version (
    id                  BIGINT       PRIMARY KEY,
    tenant_id           BIGINT       NOT NULL,
    prompt_id           BIGINT       NOT NULL,
    version             INTEGER      NOT NULL,
    content             TEXT         NOT NULL,
    variables           JSONB        NOT NULL DEFAULT '[]'::jsonb,
    status              VARCHAR(12)  NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    changelog           VARCHAR(500) NOT NULL DEFAULT '',
    created_by          BIGINT       NOT NULL,
    created_by_name     VARCHAR(64)  NOT NULL DEFAULT '',
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at        TIMESTAMPTZ,
    published_by        BIGINT,
    published_by_name   VARCHAR(64)  NOT NULL DEFAULT '',
    CONSTRAINT uk_prompt_version UNIQUE (prompt_id, version)
);
COMMENT ON TABLE prompt_version IS 'Prompt 版本：发布需关联通过的评测运行（eval_run）';

CREATE TABLE model_call_log (
    id                BIGINT        PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL,
    trace_id          VARCHAR(32)   NOT NULL DEFAULT '',
    task_id           BIGINT,
    user_id           BIGINT,
    scene             VARCHAR(32)   NOT NULL DEFAULT '',
    model_id          BIGINT,
    model_name        VARCHAR(64)   NOT NULL DEFAULT '',
    call_type         VARCHAR(12)   NOT NULL CHECK (call_type IN ('CHAT', 'EMBEDDING', 'ASR', 'OCR', 'RERANK')),
    prompt_tokens     INTEGER       NOT NULL DEFAULT 0,
    completion_tokens INTEGER       NOT NULL DEFAULT 0,
    total_tokens      INTEGER       NOT NULL DEFAULT 0,
    elapsed_ms        INTEGER       NOT NULL DEFAULT 0,
    success           BOOLEAN       NOT NULL DEFAULT TRUE,
    error_code        VARCHAR(16)   NOT NULL DEFAULT '',
    cost_cent         NUMERIC(16,4) NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_model_call_tenant_time ON model_call_log (tenant_id, created_at DESC);
CREATE INDEX idx_model_call_task ON model_call_log (task_id);
COMMENT ON TABLE model_call_log IS '模型调用流水（成本/用量统计）：量大会膨胀，建议按月分区（见设计文档 9.3）';

CREATE TABLE eval_set (
    id          BIGINT       PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL,
    name        VARCHAR(128) NOT NULL,
    scene       VARCHAR(32)  NOT NULL,
    description VARCHAR(500) NOT NULL DEFAULT '',
    item_count  INTEGER      NOT NULL DEFAULT 0,
    created_by  BIGINT       NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_eval_set_tenant ON eval_set (tenant_id, scene);
COMMENT ON TABLE eval_set IS '评测集（如 77 条验收题）';

CREATE TABLE eval_item (
    id              BIGINT       PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL,
    eval_set_id     BIGINT       NOT NULL,
    seq             INTEGER      NOT NULL,
    input           TEXT         NOT NULL,
    expected_output TEXT         NOT NULL DEFAULT '',
    criteria        TEXT         NOT NULL DEFAULT '',
    kb_ids          JSONB        NOT NULL DEFAULT '[]'::jsonb,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_eval_item_seq UNIQUE (eval_set_id, seq)
);
COMMENT ON TABLE eval_item IS '评测题目：input/期望输出/判分标准/knowledgeBaseIds';

CREATE TABLE eval_run (
    id              BIGINT       PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL,
    eval_set_id     BIGINT       NOT NULL,
    status          VARCHAR(12)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    target          JSONB        NOT NULL DEFAULT '{}'::jsonb,
    total           INTEGER      NOT NULL DEFAULT 0,
    passed          INTEGER      NOT NULL DEFAULT 0,
    pass_rate       NUMERIC(5,4) NOT NULL DEFAULT 0,
    passed_flag     BOOLEAN      NOT NULL DEFAULT FALSE,
    metrics         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    failure_samples JSONB        NOT NULL DEFAULT '[]'::jsonb,
    note            VARCHAR(500) NOT NULL DEFAULT '',
    created_by      BIGINT       NOT NULL,
    started_at      TIMESTAMPTZ,
    finished_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_eval_run_set ON eval_run (tenant_id, eval_set_id, created_at DESC);
COMMENT ON TABLE eval_run IS '评测运行：metrics 存任务成功率/引用准确率/工具准确率/平均耗时/Token/成本；failureSamples 最多 20 条';
