-- V19（C1a）：飞书等外部通道 → 御助手会话的绑定表 + 入站消息去重表。不改动 conversation / conversation_message 任何既有列。

CREATE TABLE IF NOT EXISTS conversation_channel_binding (
    id                BIGINT       PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL,
    channel           VARCHAR(32)  NOT NULL,
    user_id           BIGINT       NOT NULL,
    external_chat_id  VARCHAR(128) NOT NULL,
    chat_type         VARCHAR(16)  NOT NULL DEFAULT '',
    conversation_id   BIGINT       NOT NULL,
    last_inbound_at   TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

COMMENT ON TABLE conversation_channel_binding IS '外部通道会话绑定：同租户×通道×用户×外部会话唯一映射到一条御助手会话（按人各自一条）';
COMMENT ON COLUMN conversation_channel_binding.channel IS '通道编码：FEISHU_IM（后续可扩展 WECOM 等）';
COMMENT ON COLUMN conversation_channel_binding.external_chat_id IS '外部会话 ID：飞书 chat_id（oc_xxx）';
COMMENT ON COLUMN conversation_channel_binding.chat_type IS '外部会话类型：p2p / group';
COMMENT ON COLUMN conversation_channel_binding.conversation_id IS '绑定的御助手会话 ID（conversation.id）';
COMMENT ON COLUMN conversation_channel_binding.last_inbound_at IS '最近一次收到该绑定入站消息的时间';

CREATE UNIQUE INDEX IF NOT EXISTS uk_conv_binding_owner_chat
    ON conversation_channel_binding (tenant_id, channel, user_id, external_chat_id);
CREATE UNIQUE INDEX IF NOT EXISTS uk_conv_binding_conversation
    ON conversation_channel_binding (tenant_id, conversation_id);

CREATE TABLE IF NOT EXISTS conversation_inbound_dedupe (
    id                   BIGINT       PRIMARY KEY,
    tenant_id            BIGINT       NOT NULL,
    channel              VARCHAR(32)  NOT NULL,
    external_message_id  VARCHAR(128) NOT NULL,
    conversation_id      BIGINT       NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);

COMMENT ON TABLE conversation_inbound_dedupe IS '外部通道入站消息去重：同租户×通道×外部消息 ID 只处理一次（webhook 重推/重试不重复落库与回复）';
COMMENT ON COLUMN conversation_inbound_dedupe.external_message_id IS '飞书 message_id（om_xxx）';
COMMENT ON COLUMN conversation_inbound_dedupe.conversation_id IS '该消息落入的会话 ID（审计用，0 表示未知）';

CREATE UNIQUE INDEX IF NOT EXISTS uk_conv_inbound_dedupe
    ON conversation_inbound_dedupe (tenant_id, channel, external_message_id);
