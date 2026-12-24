package com.yushou.api.storage.dto;

import lombok.Data;

import java.util.Map;

/** 创建导出任务请求（接口设计文档 14.4）。 */
@Data
public class ExportCreateRequest {

    /** MEETING_MINUTES / TASK_RESULT / DOCUMENT_DRAFT / WORK_ITEM_BOARD / AUDIT_LOG */
    private String sourceType;

    /** 前四类来源必填；AUDIT_LOG 不填。对外统一 String 防止精度丢失。 */
    private String sourceId;

    /** 须与来源匹配，见 14.5 导出格式约定。 */
    private String format;

    /** 仅 MEETING_MINUTES / DOCUMENT_DRAFT 支持，可空。 */
    private String templateId;

    /** WORK_ITEM_BOARD / AUDIT_LOG 的附加查询条件，可空。 */
    private Map<String, Object> options;
}
