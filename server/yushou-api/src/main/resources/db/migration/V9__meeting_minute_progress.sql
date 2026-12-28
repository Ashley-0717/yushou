-- 会议纪要生成进度：异步生成期间前端轮询展示进度条（0~100）
ALTER TABLE meeting_minute
    ADD COLUMN progress SMALLINT NOT NULL DEFAULT 0;

ALTER TABLE meeting_minute
    ADD CONSTRAINT ck_meeting_minute_progress CHECK (progress BETWEEN 0 AND 100);

COMMENT ON COLUMN meeting_minute.progress IS '纪要生成进度 0~100（仅 GENERATING 状态有效）';
