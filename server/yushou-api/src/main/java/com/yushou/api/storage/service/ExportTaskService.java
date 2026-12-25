package com.yushou.api.storage.service;

/**
 * 导出任务异步执行器（接口设计文档 14.4 / 14.5）。
 *
 * <p>状态流转：PENDING → PROCESSING → SUCCEEDED / FAILED；生成文件写入 file_object（bizType=EXPORT）
 * 并回填 export_task.file_id / file_name / size_bytes。</p>
 */
public interface ExportTaskService {

    /** 异步入口：手工传递 traceId 到工作线程（接口设计文档 2.13）。 */
    void processAsync(Long exportId, String traceId);

    /** 可同步调用的执行逻辑，便于单元测试与补偿任务复用。 */
    void process(Long exportId);
}
