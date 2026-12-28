-- 日程邀请确认单（参会人 RSVP）：
-- 日程创建/更新后为每位参会人生成 CALENDAR_INVITE 待确认项，展示在「待我确认」；
-- 参会人同意后状态置为已接受（ACCEPTED），拒绝置为已拒绝（DECLINED），并回写 schedule.attendees。
-- 说明：V1 中 confirmation.confirmation_type 为列内联 CHECK，PG 自动命名为 confirmation_confirmation_type_check；
-- 先删后建保证脚本可重复执行，同时保留既有 8 类确认单类型。

ALTER TABLE confirmation DROP CONSTRAINT IF EXISTS confirmation_confirmation_type_check;

ALTER TABLE confirmation
    ADD CONSTRAINT confirmation_confirmation_type_check
    CHECK (confirmation_type IN ('CALENDAR_CREATE', 'CALENDAR_UPDATE', 'CALENDAR_DELETE',
                                 'WORK_ITEM_SYNC', 'MINUTES_DISTRIBUTE', 'MESSAGE_SEND',
                                 'DOCUMENT_DELETE', 'APPROVAL_SUBMIT', 'CALENDAR_INVITE'));
