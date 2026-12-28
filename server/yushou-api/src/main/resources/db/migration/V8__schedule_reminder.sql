-- 旧日程未配置提醒时按默认提前 20 分钟提醒补齐（新建日程在创建页默认提前 10 分钟）
UPDATE schedule
SET reminder_minutes = '[20]'::jsonb
WHERE reminder_minutes = '[]'::jsonb;

-- 日程提醒发送去重：同一日程、用户、提前分钟数、提醒时刻只发一次；日程改期后按新时刻重新提醒
CREATE TABLE schedule_reminder_log (
    id             BIGINT       PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL,
    schedule_id    BIGINT       NOT NULL,
    user_id        BIGINT       NOT NULL,
    minutes_before INTEGER      NOT NULL,
    remind_at      TIMESTAMPTZ  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uk_schedule_reminder_log
    ON schedule_reminder_log (schedule_id, user_id, minutes_before, remind_at);
CREATE INDEX idx_schedule_reminder_log_tenant ON schedule_reminder_log (tenant_id, schedule_id);
COMMENT ON TABLE schedule_reminder_log IS '日程提醒发送去重：按(日程,用户,提前分钟数,提醒时刻)唯一，命中后写入站内通知 notification';
