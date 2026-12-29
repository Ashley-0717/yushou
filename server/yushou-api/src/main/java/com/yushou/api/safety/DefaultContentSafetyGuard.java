package com.yushou.api.safety;

import com.yushou.mapper.ContentSafetyRuleMapper;
import com.yushou.model.entity.ContentSafetyRule;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * B5 内容安全统一守卫默认实现。
 *
 * <p>规则来源：
 * <ol>
 *   <li>内置 Prompt 注入检测（仅输入侧，{@link PromptInjectionDetector}）；</li>
 *   <li>数据库表 {@code content_safety_rule} 中启用的敏感词规则（按刷新间隔缓存，DB 异常时保留上次规则）；</li>
 *   <li>配置 {@code yushou.content-safety.sensitive-words} 的额外敏感词（默认动作 BLOCK）。</li>
 * </ol>
 * 指标：{@code yushou_content_safety_checks_total{sense,verdict}} 与 {@code yushou_content_safety_alerts_total{sense}}。
 * 日志只记录分类/规则名，不记录命中原文。</p>
 */
@Slf4j
@Service
public class DefaultContentSafetyGuard implements ContentSafetyGuard {

    static final String ACTION_BLOCK = "BLOCK";
    static final String ACTION_MASK = "MASK";
    static final String ACTION_ALERT = "ALERT";
    private static final Set<String> VALID_ACTIONS = Set.of(ACTION_BLOCK, ACTION_MASK, ACTION_ALERT);
    private static final int MAX_KEYWORD_LENGTH = 200;

    private final ContentSafetyProperties props;
    private final ContentSafetyRuleMapper ruleMapper;
    private final MeterRegistry meterRegistry;
    private final PromptInjectionDetector injectionDetector = new PromptInjectionDetector();
    private final Object refreshLock = new Object();

    private volatile List<KeywordRule> keywordRules = List.of();
    private volatile int maxKeywordLength = 0;
    private volatile long loadedAtMillis = 0L;

    public DefaultContentSafetyGuard(ContentSafetyProperties props,
                                     ContentSafetyRuleMapper ruleMapper,
                                     MeterRegistry meterRegistry) {
        this.props = props;
        this.ruleMapper = ruleMapper;
        this.meterRegistry = meterRegistry;
    }

    @Override
    public boolean isEnabled() {
        return props.isEnabled();
    }

    @Override
    public ContentSafetyDecision checkInput(String scene, String text) {
        return check(scene, "input", text, true);
    }

    @Override
    public ContentSafetyDecision checkOutput(String scene, String text) {
        return check(scene, "output", text, false);
    }

    @Override
    public int maxMaskKeywordLength() {
        if (!props.isEnabled()) {
            return 0;
        }
        refreshIfStale();
        return maxKeywordLength;
    }

    /** 周期刷新规则表（总开关关闭时不访问数据库）。 */
    @Scheduled(fixedDelayString = "${yushou.content-safety.rule-refresh-interval-ms:60000}")
    public void scheduledRefresh() {
        if (!props.isEnabled()) {
            return;
        }
        loadedAtMillis = 0L;
        loadRules();
    }

    private ContentSafetyDecision check(String scene, String sense, String text, boolean input) {
        if (!props.isEnabled() || text == null || text.isEmpty()) {
            return ContentSafetyDecision.pass(text);
        }
        refreshIfStale();

        boolean blockHit = false;
        boolean maskHit = false;
        boolean alertHit = false;
        int matchCount = 0;
        Set<String> categories = new LinkedHashSet<>();
        String current = text;

        if (input && props.isPromptInjectionEnabled()) {
            String patternName = injectionDetector.firstMatch(text);
            if (patternName != null) {
                blockHit = true;
                matchCount++;
                categories.add("PROMPT_INJECTION");
                log.warn("content safety prompt injection hit scene={} pattern={}", scene, patternName);
            }
        }

        String lower = text.toLowerCase(Locale.ROOT);
        String maskChar = resolveMaskChar();
        for (KeywordRule rule : keywordRules) {
            if (lower.indexOf(rule.keywordLower()) < 0) {
                continue;
            }
            matchCount++;
            categories.add(rule.category());
            if (ACTION_ALERT.equals(rule.action())) {
                alertHit = true;
                continue;
            }
            // 输出侧 BLOCK 与 MASK 统一降级为等长掩码替换，保证流式输出可继续
            if (input && ACTION_BLOCK.equals(rule.action())) {
                blockHit = true;
            } else {
                maskHit = true;
            }
            current = maskAll(current, lower, rule.keywordLower(), maskChar);
        }

        ContentSafetyVerdict verdict = blockHit
                ? ContentSafetyVerdict.BLOCK
                : (maskHit ? ContentSafetyVerdict.MASK : ContentSafetyVerdict.PASS);
        String resultText = (blockHit || maskHit) ? current : text;

        try {
            meterRegistry.counter("yushou.content.safety.checks",
                    "sense", sense,
                    "verdict", verdict.name().toLowerCase(Locale.ROOT)).increment();
            if (alertHit) {
                meterRegistry.counter("yushou.content.safety.alerts", "sense", sense).increment();
            }
        } catch (RuntimeException e) {
            log.debug("content safety metric failed: {}", e.getClass().getSimpleName());
        }

        if (verdict != ContentSafetyVerdict.PASS || alertHit) {
            log.warn("content safety hit sense={} scene={} verdict={} categories={} matchCount={}",
                    sense, scene, verdict, categories, matchCount);
        }
        return new ContentSafetyDecision(verdict, resultText, new ArrayList<>(categories), matchCount);
    }

    private void refreshIfStale() {
        long interval = Math.max(1000L, props.getRuleRefreshIntervalMs());
        if (System.currentTimeMillis() - loadedAtMillis < interval) {
            return;
        }
        loadRules();
    }

    /** 加载配置词表 + 数据库规则（DB 异常时保留内存中已有规则，失败不阻断业务）。 */
    private void loadRules() {
        synchronized (refreshLock) {
            long now = System.currentTimeMillis();
            long interval = Math.max(1000L, props.getRuleRefreshIntervalMs());
            if (loadedAtMillis != 0L && now - loadedAtMillis < interval) {
                return;
            }
            List<KeywordRule> merged = new ArrayList<>();
            Set<String> seen = new HashSet<>();

            for (String word : parseWords(props.getSensitiveWords())) {
                addRule(merged, seen, word, ACTION_BLOCK, "CONFIG");
            }
            try {
                List<ContentSafetyRule> rows = ruleMapper.selectEnabledRules();
                if (rows != null) {
                    for (ContentSafetyRule row : rows) {
                        if (row == null || row.getKeyword() == null) {
                            continue;
                        }
                        String keyword = row.getKeyword().trim();
                        if (keyword.isEmpty() || keyword.length() > MAX_KEYWORD_LENGTH) {
                            continue;
                        }
                        String action = normalizeAction(row.getAction());
                        String category = row.getCategory() == null || row.getCategory().isBlank()
                                ? "SENSITIVE" : row.getCategory().trim();
                        addRule(merged, seen, keyword, action, category);
                    }
                }
            } catch (RuntimeException e) {
                log.warn("content safety rule refresh failed, keep previous rules: {}",
                        e.getClass().getSimpleName());
            }

            int maxLen = 0;
            for (KeywordRule rule : merged) {
                maxLen = Math.max(maxLen, rule.keywordLower().length());
            }
            this.keywordRules = List.copyOf(merged);
            this.maxKeywordLength = maxLen;
            this.loadedAtMillis = now;
        }
    }

    private static void addRule(List<KeywordRule> target, Set<String> seen,
                                String keyword, String action, String category) {
        String lower = keyword.toLowerCase(Locale.ROOT);
        if (lower.isEmpty() || lower.length() > MAX_KEYWORD_LENGTH) {
            return;
        }
        if (!seen.add(lower)) {
            return;
        }
        target.add(new KeywordRule(keyword, lower, action, category));
    }

    private static List<String> parseWords(String raw) {
        List<String> words = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return words;
        }
        for (String part : raw.split("[,\\n]")) {
            String word = part.trim();
            if (!word.isEmpty() && word.length() <= MAX_KEYWORD_LENGTH) {
                words.add(word);
            }
        }
        return words;
    }

    private static String normalizeAction(String action) {
        if (action == null) {
            return ACTION_BLOCK;
        }
        String normalized = action.trim().toUpperCase(Locale.ROOT);
        return VALID_ACTIONS.contains(normalized) ? normalized : ACTION_BLOCK;
    }

    private String resolveMaskChar() {
        String mc = props.getMaskChar();
        if (mc == null || mc.isBlank()) {
            return "*";
        }
        String trimmed = mc.trim();
        return trimmed.substring(0, 1);
    }

    /**
     * 将文本中所有出现的词替换为等长掩码。lowerOriginal 为原文的小写镜像（与 text 等长）。
     */
    static String maskAll(String text, String lowerOriginal, String keywordLower, String maskChar) {
        int len = keywordLower.length();
        if (len == 0) {
            return text;
        }
        String mask = maskChar.repeat(len);
        StringBuilder sb = null;
        int from = 0;
        while (true) {
            int idx = lowerOriginal.indexOf(keywordLower, from);
            if (idx < 0 || idx + len > text.length()) {
                break;
            }
            if (sb == null) {
                sb = new StringBuilder(text);
            }
            sb.replace(idx, idx + len, mask);
            from = idx + len;
        }
        return sb == null ? text : sb.toString();
    }

    private record KeywordRule(String keyword, String keywordLower, String action, String category) {
    }
}
