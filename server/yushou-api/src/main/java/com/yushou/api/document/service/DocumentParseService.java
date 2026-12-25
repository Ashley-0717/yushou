package com.yushou.api.document.service;

/**
 * 文档解析异步执行器（8.1 上传后的 PARSE 步骤）：
 *  - 从 MinIO 读取原文件 → DocumentParsePipeline 解析 → 回写 document.parse_*；
 *  - 解析成功后，对文档已关联的知识库自动切片/向量化（清理旧切片→写入新切片→刷新计数）；
 *  - 解析失败写入 parse_error（{errorCode,errorMessage,userTip}），任务/步骤置 FAILED。
 */
public interface DocumentParseService {

    void runParse(long taskId, long stepId, long documentId, long tenantId, long userId, String traceId);
}
