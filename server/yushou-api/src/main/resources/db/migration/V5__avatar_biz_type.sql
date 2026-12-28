-- V5__avatar_biz_type.sql
-- 需求一 / B1-1：文件业务类型新增 AVATAR（用户头像，仅 png/jpg/jpeg/webp，≤2MB）
-- 说明：V1 中 file_object.biz_type 为列内联 CHECK，PG 自动命名为 file_object_biz_type_check；
-- 先删后建保证脚本可重复执行，同时保留既有 5 类业务类型。
-- 依赖：本脚本与日程优先级/描述迁移（V4）相互独立，可分别执行。

ALTER TABLE file_object DROP CONSTRAINT IF EXISTS file_object_biz_type_check;

ALTER TABLE file_object
    ADD CONSTRAINT file_object_biz_type_check
    CHECK (biz_type IN ('MEETING_AUDIO', 'ATTACHMENT', 'IMAGE', 'DOCUMENT', 'EXPORT', 'AVATAR'));
