package com.yushou.api.modules.common.port;

import java.util.Map;

/**
 * 任务编排底座（M2，第十三章）端口：10.4 发起转写、10.7 生成纪要、12.4 提取待办通过它创建/查询异步任务。
 *
 * <p>M2 未就绪时由 {@code B3PortStubAutoConfiguration} 提供开发占位实现；
 * 真实实现交付后注册自己的 Bean 即可自动覆盖占位实现，业务代码无需改动。</p>
 */
public interface TaskPort {

    /** 创建异步任务（对应 13.1）。返回的任务初始状态应为 CREATED。 */
    TaskCreated createTask(CreateTaskCommand command);

    /** 查询任务详情（对应 13.3），用于失败定位与结果读取。 */
    TaskInfo getTask(String taskId);

    /**
     * @param scene 任务场景：MEETING_MINUTES / TASK_COLLABORATION 等（附录 A Scene）
     * @param input 原始输入（如 meetingId、sourceType/sourceId、instruction 等）
     */
    record CreateTaskCommand(String scene, String title, String tenantId, String userId, Map<String, Object> input) {
    }

    record TaskCreated(String taskId, String status) {
    }

    record TaskInfo(String taskId, String scene, String status, String resultSummary,
                    Map<String, Object> outputRefs, String errorCode, String errorMessage) {
    }
}
