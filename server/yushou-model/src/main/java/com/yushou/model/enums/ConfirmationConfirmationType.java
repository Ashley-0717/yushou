package com.yushou.model.enums;

/**
 * confirmation.confirmation_type 的取值枚举（按新 V1 基线 CHECK 约束生成）。
 */
public enum ConfirmationConfirmationType {
    CALENDAR_CREATE,
    CALENDAR_UPDATE,
    CALENDAR_DELETE,
    WORK_ITEM_SYNC,
    MINUTES_DISTRIBUTE,
    MESSAGE_SEND,
    DOCUMENT_DELETE,
    APPROVAL_SUBMIT,
    /** 日程邀请：参会人收到日程创建/更新后生成的待回复邀请（同意=已接受，拒绝=已拒绝）。 */
    CALENDAR_INVITE
}
