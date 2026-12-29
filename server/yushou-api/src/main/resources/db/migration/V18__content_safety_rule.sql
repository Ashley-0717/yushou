-- B5 内容安全（批次 1）：全局敏感词规则表，由 DefaultContentSafetyGuard 周期刷新加载
-- 说明：内置 Prompt 注入模式在代码内维护（PromptInjectionDetector）；本表只存自定义敏感词/关键词
-- action：BLOCK=输入命中阻断（输出命中降级为脱敏）；MASK=脱敏替换；ALERT=仅告警放行
CREATE TABLE content_safety_rule (
    id          BIGINT       PRIMARY KEY,
    keyword     VARCHAR(200) NOT NULL,
    action      VARCHAR(16)  NOT NULL DEFAULT 'BLOCK',
    category    VARCHAR(32)  NOT NULL DEFAULT 'SENSITIVE',
    enabled     BOOLEAN      NOT NULL DEFAULT TRUE,
    remark      VARCHAR(200) NOT NULL DEFAULT '',
    created_by  BIGINT,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_content_safety_keyword
    ON content_safety_rule (lower(keyword)) WHERE deleted_at IS NULL;
CREATE INDEX idx_content_safety_enabled
    ON content_safety_rule (enabled) WHERE deleted_at IS NULL AND enabled = TRUE;
COMMENT ON TABLE content_safety_rule IS 'B5 内容安全敏感词规则（全局）；enabled=true 且未删除的规则由 DefaultContentSafetyGuard 周期刷新';
COMMENT ON COLUMN content_safety_rule.keyword IS '关键词（大小写不敏感子串匹配）';
COMMENT ON COLUMN content_safety_rule.action IS '命中动作：BLOCK=阻断（输出侧降级脱敏）/ MASK=脱敏替换 / ALERT=仅告警放行';
COMMENT ON COLUMN content_safety_rule.category IS '规则分类，用于日志与指标区分（SENSITIVE/CUSTOM 等）';
