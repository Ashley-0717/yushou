package com.yushou.api.task.service;

import com.yushou.api.framework.auth.UserPrincipal;

import java.util.Map;

/**
 * 任务场景处理器（Step 6.3）：在 {@code TaskRunServiceImpl} 默认的本地场景结果生成之前，
 * 按 scene（以及 input.operation 等）匹配并接管任务执行，用于 12.4 提取待办等场景。
 *
 * <p>Spring 容器自动收集所有实现；{@link #supports} 返回 true 的处理器按注入顺序优先执行。</p>
 */
public interface TaskSceneHandler {

    boolean supports(String scene, Map<String, Object> input);

    Result handle(Context context);

    record Context(long taskId, long tenantId, long userId, UserPrincipal actor,
                   String scene, Map<String, Object> input) {
    }

    record Result(String summary, Map<String, Object> outputRefs) {
    }
}
