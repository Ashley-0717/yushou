package com.yushou.api.knowledge.support;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 查询核心词提取与词面命中判断（确定性规则，不依赖分词模型）：
 *  - 中文按连续汉字切 2-gram，去掉疑问词（什么/怎么/如何/为什么/哪些…）与首尾客套词（请问/帮我/一下…）；
 *  - 英文/数字按词切分，保留长度 ≥ 2 的非停用词；
 *  - 纯疑问/客套查询提取不到核心词时返回空列表，调用方应视为“不做词面过滤”，避免“为什么”这类查询永远无结果。
 */
public final class QueryTerms {

    /** 出现在任意位置都视为疑问/语气成分的短语（长词在前，避免被短词先截断）。 */
    private static final List<String> ANYWHERE_STOPS = List.of(
            "为什么", "是什么", "什么是", "什么样", "怎么样", "怎么办", "什么意思", "啥意思",
            "可不可以", "能不能", "是不是", "有没有", "哪些", "哪个", "哪里", "什么", "怎么",
            "如何", "多少", "是否", "能否", "可否", "为啥", "啥");

    /** 仅从查询首尾剥离的客套/指示短语（长词在前）。 */
    private static final List<String> EDGE_STOPS = List.of(
            "请问一下", "我想知道", "帮我查一下", "帮我查", "告诉我", "想知道", "介绍一下",
            "说明一下", "解释一下", "请问", "帮忙", "帮我", "一下", "关于", "有关", "以及",
            "还有", "可以");

    /** 首尾需要剥掉的单字助词。 */
    private static final String SINGLE_EDGE_STOPS = "的了吗呢啊吧呀呗";

    /** 单独成词时没有检索意义的单字虚词。 */
    private static final Set<String> SINGLE_STOP_WORDS = Set.of(
            "的", "了", "吗", "呢", "啊", "吧", "呀", "呗", "和", "与", "及", "或", "是",
            "在", "中", "里", "上", "下", "对", "我", "你", "他", "它", "这", "那", "有",
            "请", "帮", "看", "把", "被", "给", "就", "都", "也", "还", "又", "很", "太",
            "更", "最", "要", "能", "会", "可", "想", "问", "说", "用", "做", "个", "些");

    /** 英文停用词（小写）。 */
    private static final Set<String> EN_STOP_WORDS = Set.of(
            "a", "an", "the", "is", "are", "am", "was", "were", "be", "been", "being",
            "do", "does", "did", "to", "of", "in", "on", "at", "for", "with", "and", "or",
            "about", "how", "what", "why", "which", "who", "whom", "when", "where", "can",
            "could", "should", "would", "will", "shall", "may", "might", "i", "you", "he",
            "she", "it", "we", "they", "me", "my", "your", "our", "their", "this", "that",
            "these", "those", "please", "tell", "explain", "introduce", "vs", "versus",
            "from", "by", "as", "if", "then", "than", "so", "not", "no", "yes");

    private QueryTerms() {
    }

    /**
     * 提取查询的核心词：中文 2-gram 与英文/数字词；无法提取时返回空列表（调用方不做词面过滤）。
     */
    public static List<String> extract(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String lower = query.toLowerCase(Locale.ROOT);
        Set<String> terms = new LinkedHashSet<>();
        for (Run run : splitRuns(lower)) {
            if (run.cjk) {
                terms.addAll(cjkTerms(run.text));
            } else if (run.text.length() >= 2 && !EN_STOP_WORDS.contains(run.text)) {
                terms.add(run.text);
            }
        }
        return new ArrayList<>(terms);
    }

    /**
     * 切片内容是否命中查询核心词：核心词为空时视为通过（不做词面过滤）。
     * 中文核心词按子串匹配；英文/数字核心词按词边界匹配，避免 rag 命中 storage。
     */
    public static boolean matches(String content, List<String> terms) {
        if (terms == null || terms.isEmpty()) {
            return true;
        }
        if (content == null || content.isBlank()) {
            return false;
        }
        String lower = content.toLowerCase(Locale.ROOT);
        for (String term : terms) {
            if (isAsciiWord(term)) {
                if (containsWord(lower, term)) {
                    return true;
                }
            } else if (lower.contains(term)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsWord(String content, String word) {
        int from = 0;
        while (true) {
            int idx = content.indexOf(word, from);
            if (idx < 0) {
                return false;
            }
            int end = idx + word.length();
            boolean leftOk = idx == 0 || !isAsciiAlnum(content.charAt(idx - 1));
            boolean rightOk = end >= content.length() || !isAsciiAlnum(content.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            from = idx + 1;
        }
    }

    private static List<String> cjkTerms(String run) {
        String s = run;
        for (String stop : ANYWHERE_STOPS) {
            s = s.replace(stop, " ");
        }
        List<String> terms = new ArrayList<>();
        for (String part : s.trim().split("\\s+")) {
            String p = stripEdges(part);
            if (p.isEmpty()) {
                continue;
            }
            if (p.length() == 1) {
                if (!SINGLE_STOP_WORDS.contains(p)) {
                    terms.add(p);
                }
                continue;
            }
            for (int i = 0; i + 1 < p.length(); i++) {
                terms.add(p.substring(i, i + 2));
            }
        }
        return terms;
    }

    private static String stripEdges(String part) {
        String s = part;
        boolean changed = true;
        while (changed && !s.isEmpty()) {
            changed = false;
            for (String stop : EDGE_STOPS) {
                if (s.startsWith(stop)) {
                    s = s.substring(stop.length());
                    changed = true;
                    break;
                }
            }
            if (changed) {
                continue;
            }
            for (String stop : EDGE_STOPS) {
                if (s.endsWith(stop)) {
                    s = s.substring(0, s.length() - stop.length());
                    changed = true;
                    break;
                }
            }
        }
        while (!s.isEmpty() && SINGLE_EDGE_STOPS.indexOf(s.charAt(0)) >= 0) {
            s = s.substring(1);
        }
        while (!s.isEmpty() && SINGLE_EDGE_STOPS.indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1);
        }
        return s.trim();
    }

    private static List<Run> splitRuns(String text) {
        List<Run> runs = new ArrayList<>();
        StringBuilder cjk = new StringBuilder();
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (isHan(ch)) {
                flushWord(word, runs);
                cjk.append(ch);
            } else if (isAsciiAlnum(ch)) {
                flushCjk(cjk, runs);
                word.append(ch);
            } else {
                flushCjk(cjk, runs);
                flushWord(word, runs);
            }
        }
        flushCjk(cjk, runs);
        flushWord(word, runs);
        return runs;
    }

    private static void flushCjk(StringBuilder cjk, List<Run> runs) {
        if (cjk.length() > 0) {
            runs.add(new Run(true, cjk.toString()));
            cjk.setLength(0);
        }
    }

    private static void flushWord(StringBuilder word, List<Run> runs) {
        if (word.length() > 0) {
            runs.add(new Run(false, word.toString()));
            word.setLength(0);
        }
    }

    private static boolean isHan(char ch) {
        return Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN;
    }

    private static boolean isAscii(char ch) {
        return ch < 128;
    }

    private static boolean isAsciiWord(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!isAscii(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiAlnum(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9');
    }

    private record Run(boolean cjk, String text) {
    }
}
