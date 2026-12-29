package com.yushou.api.supervisor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 规则兜底分类器：模型不可用、没有密钥、返回不可信时，按关键词给 6 个场景打分。
 *
 * <p>强特征 2 分、弱特征 1 分；同分并列视为「拿不准」，把把握程度压到阈值以下，
 * 由 {@link SupervisorRouter} 转成澄清，不硬路由、不误落库。
 */
public class RuleIntentClassifier implements IntentClassifier {

    private record Keyword(String text, int weight) {
    }

    private static final Map<String, List<Keyword>> KEYWORDS = new LinkedHashMap<>();

    static {
        register(SupervisorScenes.MEETING_MINUTES, 2,
                "会议纪要", "纪要", "转写", "录音", "会议记录", "逐字稿", "说话人", "会议小结", "会后总结");
        register(SupervisorScenes.DOCUMENT_PROCESSING, 2,
                "摘要", "文档对比", "比对", "起草", "初稿", "导出", "文档解析", "生成报告", "上传文件", "合同比对", "写一份", "拟一份");
        register(SupervisorScenes.DOCUMENT_PROCESSING, 1, "文档", "文件", "pdf", "附件");
        register(SupervisorScenes.SCHEDULE_MANAGEMENT, 2,
                "日程", "会议室", "约个会", "安排会议", "改期", "取消会议", "预约", "排期", "日历",
                "定个时间", "开会时间", "冲突检测", "约会议");
        register(SupervisorScenes.KNOWLEDGE_QA, 2,
                "制度", "规定", "标准", "政策", "知识库", "报销", "补贴", "流程", "依据", "引用", "差旅", "手册", "规范");
        register(SupervisorScenes.KNOWLEDGE_QA, 1,
                "怎么", "为什么", "是什么", "多少", "哪些", "请问", "查一下", "有没有", "能不能", "谁", "吗", "？", "?");
        register(SupervisorScenes.TASK_COLLABORATION, 2,
                "待办", "任务分派", "指派", "拆解", "看板", "负责人", "跟进", "同步飞书任务", "分配", "任务协同", "进度");
        register(SupervisorScenes.TASK_COLLABORATION, 1, "截止", "清单");
        register(SupervisorScenes.GENERAL, 2,
                "你好", "早上好", "下午好", "晚上好", "谢谢", "在吗", "你是谁", "讲个笑话", "天气",
                "拜拜", "哈喽", "hello", "hi", "辛苦了", "周末愉快", "没事了", "闲聊", "聊聊");
    }

    private static void register(String scene, int weight, String... words) {
        List<Keyword> list = KEYWORDS.computeIfAbsent(scene, k -> new ArrayList<>());
        for (String word : words) {
            list.add(new Keyword(word.toLowerCase(Locale.ROOT), weight));
        }
    }

    /** 对外暴露打分结果，便于路由器取候选场景与排查 */
    public Map<String, Integer> score(String content, boolean hasAttachments) {
        String text = content == null ? "" : content.toLowerCase(Locale.ROOT);
        Map<String, Integer> scores = new LinkedHashMap<>();
        for (String scene : SupervisorScenes.ORDER) {
            scores.put(scene, 0);
        }
        for (Map.Entry<String, List<Keyword>> entry : KEYWORDS.entrySet()) {
            int sum = 0;
            for (Keyword keyword : entry.getValue()) {
                if (text.contains(keyword.text())) {
                    sum += keyword.weight();
                }
            }
            scores.merge(entry.getKey(), sum, Integer::sum);
        }
        // 与原 routeScene 口径一致：带附件优先视为文档处理
        if (hasAttachments) {
            scores.merge(SupervisorScenes.DOCUMENT_PROCESSING, 4, Integer::sum);
        }
        return scores;
    }

    @Override
    public RouteDecision classify(String content, boolean hasAttachments) {
        Map<String, Integer> scores = score(content, hasAttachments);
        List<String> ranked = ranked(scores);
        String topScene = ranked.get(0);
        int top = scores.getOrDefault(topScene, 0);
        int second = ranked.size() > 1 ? scores.getOrDefault(ranked.get(1), 0) : 0;
        List<String> candidates = candidates(ranked, scores);

        // 完全没有特征：问句归知识问答、其余归日常对话，不再一律塞给知识问答
        if (top == 0) {
            String fallback = looksLikeQuestion(content == null ? "" : content)
                    ? SupervisorScenes.KNOWLEDGE_QA : SupervisorScenes.GENERAL;
            return new RouteDecision(fallback, 0.70, RouteDecision.SOURCE_RULE, false, "", candidates);
        }

        double confidence;
        if (hasAttachments && SupervisorScenes.DOCUMENT_PROCESSING.equals(topScene)) {
            confidence = 0.95;
        } else if (top >= 2 && top == second) {
            // 两个场景同分：把握程度压到阈值以下，交由路由器转成澄清，不硬路由
            confidence = 0.45;
        } else if (top >= 4 && top - second >= 2) {
            confidence = 0.95;
        } else if (top >= 2 && top - second >= 2) {
            confidence = 0.88;
        } else if (top >= 2) {
            confidence = 0.78;
        } else if (second == 0) {
            confidence = 0.75;
        } else {
            confidence = 0.45; // 两个场景并列，拿不准
        }
        return new RouteDecision(topScene, confidence, RouteDecision.SOURCE_RULE, false, "", candidates);
    }

    /** 得分从高到低；同分按 6 场景固定顺序，保证结果可复现 */
    public List<String> ranked(Map<String, Integer> scores) {
        List<String> scenes = new ArrayList<>(SupervisorScenes.ORDER);
        scenes.sort(Comparator.<String>comparingInt(s -> -scores.getOrDefault(s, 0))
                .thenComparingInt(SupervisorScenes.ORDER::indexOf));
        return scenes;
    }

    /** 澄清候选：取有得分的前几个，全无得分时给两个最常见的去处 */
    public List<String> candidates(List<String> ranked, Map<String, Integer> scores) {
        Set<String> result = new LinkedHashSet<>();
        for (String scene : ranked) {
            if (result.size() >= 3) {
                break;
            }
            if (scores.getOrDefault(scene, 0) > 0) {
                result.add(scene);
            }
        }
        if (result.isEmpty()) {
            result.add(SupervisorScenes.KNOWLEDGE_QA);
            result.add(SupervisorScenes.GENERAL);
        }
        return List.copyOf(result);
    }

    private static boolean looksLikeQuestion(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String mark : List.of("?", "？", "吗", "呢", "如何", "怎么", "为什么", "多少", "哪些",
                "请问", "查一下", "有没有", "能不能", "是什么")) {
            if (lower.contains(mark)) {
                return true;
            }
        }
        return false;
    }
}
