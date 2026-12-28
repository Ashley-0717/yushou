-- V4__schedule_priority_and_description.sql
-- 需求二：日程优先级与描述（前端优化 FE-2）
-- 存量行由 DEFAULT 自动回填：priority='MEDIUM'、description=''

ALTER TABLE schedule
    ADD COLUMN IF NOT EXISTS priority VARCHAR(8) NOT NULL DEFAULT 'MEDIUM',
    ADD COLUMN IF NOT EXISTS description VARCHAR(1000) NOT NULL DEFAULT '';

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_schedule_priority' AND conrelid = 'schedule'::regclass
    ) THEN
        ALTER TABLE schedule
            ADD CONSTRAINT ck_schedule_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT'));
    END IF;
END $$;

ALTER TABLE schedule_draft
    ADD COLUMN IF NOT EXISTS priority VARCHAR(8) NOT NULL DEFAULT 'MEDIUM',
    ADD COLUMN IF NOT EXISTS description VARCHAR(1000) NOT NULL DEFAULT '';

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_schedule_draft_priority' AND conrelid = 'schedule_draft'::regclass
    ) THEN
        ALTER TABLE schedule_draft
            ADD CONSTRAINT ck_schedule_draft_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT'));
    END IF;
END $$;
