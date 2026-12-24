package com.yushou.api.workbench.enums;

/**
 * 工作台场景入口（接口文档 6.2 / 附录 A Scene 枚举；V1.0 不包含 V1.1 预留的 APPROVAL 与仅对话用的 GENERAL）。
 */
public enum SceneDef {

    MEETING_MINUTES("会议纪要", "录音转写、生成纪要与待办", 1),
    DOCUMENT_PROCESSING("文档处理", "文档解析、摘要、比对与初稿", 2),
    SCHEDULE_MANAGEMENT("日程管理", "自然语言创建日程与冲突提醒", 3),
    KNOWLEDGE_QA("知识问答", "基于企业知识库的带引用问答", 4),
    TASK_COLLABORATION("任务协同", "待办拆解、看板与同步", 5);

    private final String displayName;
    private final String description;
    private final int sort;

    SceneDef(String displayName, String description, int sort) {
        this.displayName = displayName;
        this.description = description;
        this.sort = sort;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public int sort() {
        return sort;
    }
}
