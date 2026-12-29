package com.yushou.api.conversation.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 会话追问的检索改写支持（本地抽取式回答使用，不依赖大模型）：
 *  - 追问识别：含指代/承接线索（它、这个、上述、继续、呢…）的消息视为依赖上文的追问；
 *  - 检索候选：追问优先用「上一轮用户问题 + 当前问题」合并检索、当前问题兜底；
 *    普通问题先按当前问题检索，无结果时再用合并检索兜底，避免误伤切换新话题的提问。
 */
public final class ConversationQuerySupport {

    /** 指代/承接线索：命中即视为依赖上一轮用户问题的追问（单字「该/此」易误伤“应该/因此”等，不纳入） */
    private static final List<String> FOLLOW_UP_CUES = List.of(
            "它", "这个", "那个", "这些", "那些", "这种", "那种",
            "上述", "上面", "前面", "刚才", "之前", "然后", "接着", "继续", "还有", "另外",
            "同样", "呢");

    private ConversationQuerySupport() {
    }

    /** 是否像追问（依赖上一轮用户问题才能理解） */
    public static boolean isFollowUpQuery(String current) {
        if (current == null || current.isBlank()) {
            return false;
        }
        // “其他/其它”是普通限定词，不当作指代“它”
        String text = current.trim().toLowerCase(Locale.ROOT).replace("其他", "").replace("其它", "");
        for (String cue : FOLLOW_UP_CUES) {
            if (text.contains(cue)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 生成有序去重的检索候选：
     *  - 无上文：仅当前问题；
     *  - 追问：合并检索优先（上文 + 当前），当前问题兜底；
     *  - 普通问题：当前问题优先，合并检索兜底。
     */
    public static List<String> searchCandidates(String current, String previous) {
        String cur = current == null ? "" : current.trim();
        if (cur.isEmpty()) {
            return List.of();
        }
        String prev = previous == null ? "" : previous.trim();
        if (prev.isEmpty()) {
            return List.of(cur);
        }
        List<String> candidates = new ArrayList<>(2);
        if (isFollowUpQuery(cur)) {
            candidates.add(prev + " " + cur);
            candidates.add(cur);
        } else {
            candidates.add(cur);
            candidates.add(prev + " " + cur);
        }
        return candidates;
    }
}
