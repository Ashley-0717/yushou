package com.yushou.api.storage.service;

import com.yushou.api.storage.dto.ExportCreateRequest;
import com.yushou.api.storage.dto.ExportCreateResponse;
import com.yushou.api.storage.dto.ExportTaskResponse;

/**
 * 导出任务服务（接口设计文档 14.4 / 14.5）。
 */
public interface ExportService {

    /** 14.4 创建导出任务：校验来源/格式/权限 → 落 PENDING 任务 → 异步执行 → 返回 202。 */
    ExportCreateResponse create(ExportCreateRequest request);

    /** 14.5 查询导出任务：仅发起人；AUDIT_LOG 还需 audit:export。 */
    ExportTaskResponse get(Long exportId);
}
