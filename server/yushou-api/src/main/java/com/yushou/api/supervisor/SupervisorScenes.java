package com.yushou.api.supervisor;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A1 总调度的 6 个场景出口：5 个业务场景（与工作台 SceneDef 一致）+ GENERAL（日常对话）。
 *
 * <p>这是路由包内部的唯一场景口径，分类器、路由器、评测执行器共用，避免各处各写一套枚举。
 */
public final class SupervisorScenes {

    public static final String MEETING_MINUTES = "MEETING_MINUTES";
    public static final String DOCUMENT_PROCESSING = "DOCUMENT_PROCESSING";
    public static final String SCHEDULE_MANAGEMENT = "SCHEDULE_MANAGEMENT";
    public static final String KNOWLEDGE_QA = "KNOWLEDGE_QA";
    public static final String TASK_COLLABORATION = "TASK_COLLABORATION";
    public static final String GENERAL = "GENERAL";

    /** 合法场景集合，顺序与工作台 SceneDef.sort 一致，GENERAL 放最后 */
    public static final List<String> ORDER = List.of(
            MEETING_MINUTES, DOCUMENT_PROCESSING, SCHEDULE_MANAGEMENT,
            KNOWLEDGE_QA, TASK_COLLABORATION, GENERAL);

    public static final Set<String> SCENES = Set.copyOf(ORDER);

    /** 场景中文名，仅用于澄清问题时给人看 */
    public static final Map<String, String> DISPLAY_NAMES = Map.of(
            MEETING_MINUTES, "会议纪要",
            DOCUMENT_PROCESSING, "文档处理",
            SCHEDULE_MANAGEMENT, "日程管理",
            KNOWLEDGE_QA, "知识问答",
            TASK_COLLABORATION, "任务协同",
            GENERAL, "日常对话");

    private SupervisorScenes() {
    }

    public static String displayName(String scene) {
        return DISPLAY_NAMES.getOrDefault(scene, scene == null ? "" : scene);
    }

    public static boolean isValid(String scene) {
        return scene != null && SCENES.contains(scene);
    }
}
