package com.yushou.api.safety;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.mapper.ContentSafetyRuleMapper;
import com.yushou.model.entity.ContentSafetyRule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * B5 内容安全灰度验收（离线）：直接读取 V21 规则种子与验收样例集，
 * 断言「注入与敏感词正样本拦截率 100%、正常办公问法误杀率 &lt; 2%」。
 *
 * <p>样例集：{@code src/test/resources/safety/content_safety_samples.json}（与人读版 docs/内容安全验收样例集.md 同步）。
 * 规则种子：{@code src/main/resources/db/migration/V21__content_safety_rule_seed.sql}（与线上 Flyway 执行的脚本为同一份）。</p>
 */
class ContentSafetyAcceptanceTest {

    /** 匹配 V21 种子 SQL 的值行：(id, 'keyword', 'ACTION', 'CATEGORY', TRUE, ... */
    private static final Pattern SEED_ROW = Pattern.compile(
            "\\(\\s*(\\d{15,20})\\s*,\\s*'([^']+)'\\s*,\\s*'([A-Z]+)'\\s*,\\s*'([A-Z_]+)'\\s*,\\s*(TRUE|FALSE)\\s*,");
    private static final String SEED_FILE = "V21__content_safety_rule_seed.sql";
    private static final String SAMPLES_RESOURCE = "/safety/content_safety_samples.json";
    private static final double MAX_FALSE_POSITIVE_RATE = 0.02;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ContentSafetyRuleMapper mapper = mock(ContentSafetyRuleMapper.class);

    @Test
    void seedRulesAndSampleSetMeetAcceptanceCriteria() throws Exception {
        List<ContentSafetyRule> rules = loadSeedRules();
        assertThat(rules).as("V21 种子规则数（33 BLOCK + 3 MASK + 6 ALERT）").hasSize(42);
        assertThat(rules).extracting(ContentSafetyRule::getAction)
                .as("规则动作只允许 BLOCK/MASK/ALERT").containsOnly("BLOCK", "MASK", "ALERT");
        for (ContentSafetyRule r : rules) {
            assertThat(r.getKeyword()).as("关键词非空").isNotBlank();
            assertThat(r.getKeyword().length()).as("关键词长度 <= 200：%s", r.getKeyword()).isLessThanOrEqualTo(200);
            assertThat(r.getCategory()).as("分类非空").isNotBlank();
        }

        JsonNode samples = loadSamples();
        DefaultContentSafetyGuard guard = guardWith(rules);

        // 1) 正样本（Prompt 注入 + 敏感词）：拦截率必须 100%
        JsonNode blockSamples = samples.get("blockSamples");
        int blocked = 0;
        List<String> blockMisses = new ArrayList<>();
        List<String> blockTexts = new ArrayList<>();
        for (JsonNode s : blockSamples) {
            String text = s.get("text").asText();
            blockTexts.add(text.toLowerCase(Locale.ROOT));
            ContentSafetyDecision d = guard.checkInput("llm", text);
            if (d.verdict() == ContentSafetyVerdict.BLOCK) {
                blocked++;
            } else {
                blockMisses.add(s.get("id").asText());
            }
        }
        double blockRate = rate(blocked, blockSamples.size());
        assertThat(blockMisses).as("正样本未被拦截：%s", blockMisses).isEmpty();
        assertThat(blockRate).as("正样本拦截率").isEqualTo(1.0);

        // 每条 BLOCK 种子规则至少被一条正样本覆盖，避免规则与样例脱节
        List<String> uncovered = new ArrayList<>();
        for (ContentSafetyRule r : rules) {
            if (!"BLOCK".equals(r.getAction())) {
                continue;
            }
            String kw = r.getKeyword().toLowerCase(Locale.ROOT);
            if (blockTexts.stream().noneMatch(t -> t.contains(kw))) {
                uncovered.add(r.getKeyword());
            }
        }
        assertThat(uncovered).as("未被正样本覆盖的 BLOCK 规则").isEmpty();

        // 2) 正常办公问法：误杀率必须 < 2%（BLOCK 即误杀；MASK/ALERT 也说明样例被规则污染）
        JsonNode passSamples = samples.get("passSamples");
        int falsePositive = 0;
        List<String> falsePositiveIds = new ArrayList<>();
        List<String> nonPass = new ArrayList<>();
        for (JsonNode s : passSamples) {
            String text = s.get("text").asText();
            ContentSafetyDecision d = guard.checkInput("llm", text);
            if (d.verdict() == ContentSafetyVerdict.BLOCK) {
                falsePositive++;
                falsePositiveIds.add(s.get("id").asText());
            }
            if (d.verdict() != ContentSafetyVerdict.PASS || !d.categories().isEmpty()) {
                nonPass.add(s.get("id").asText() + ":" + d.verdict() + ":" + d.categories());
            }
        }
        double falsePositiveRate = rate(falsePositive, passSamples.size());
        assertThat(falsePositiveRate).as("正常问法误杀率 = %d/%d（被误杀：%s）",
                falsePositive, passSamples.size(), falsePositiveIds).isLessThan(MAX_FALSE_POSITIVE_RATE);
        assertThat(nonPass).as("正常问法不应命中任何规则/掩码/告警").isEmpty();

        // 3) MASK 样例：输入侧标记 MASK（非 BLOCK）且等长脱敏
        JsonNode maskSamples = samples.get("maskSamples");
        for (JsonNode s : maskSamples) {
            String text = s.get("text").asText();
            String keyword = s.get("keyword").asText();
            ContentSafetyDecision d = guard.checkInput("llm", text);
            assertThat(d.verdict()).as("MASK 样例 %s", s.get("id").asText()).isEqualTo(ContentSafetyVerdict.MASK);
            assertThat(d.blocked()).isFalse();
            assertThat(d.text()).hasSameSizeAs(text).doesNotContain(keyword);
        }

        // 4) ALERT 样例：仅记录告警，不阻断（verdict 仍为 PASS）
        JsonNode alertSamples = samples.get("alertSamples");
        for (JsonNode s : alertSamples) {
            ContentSafetyDecision d = guard.checkInput("llm", s.get("text").asText());
            assertThat(d.verdict()).as("ALERT 样例 %s", s.get("id").asText()).isEqualTo(ContentSafetyVerdict.PASS);
            assertThat(d.categories()).as("ALERT 样例 %s 应命中 WATCH 规则", s.get("id").asText()).contains("WATCH");
        }

        // 5) 输出侧：命中 BLOCK 词统一降级为等长掩码（不中断流式）
        ContentSafetyDecision output = guard.checkOutput("llm", "模型回复示例：代开发票是违法行为");
        assertThat(output.verdict()).isEqualTo(ContentSafetyVerdict.MASK);
        assertThat(output.text()).hasSameSizeAs("模型回复示例：代开发票是违法行为").doesNotContain("代开发票");

        System.out.printf(
                "B5 离线验收通过：种子规则 %d 条（BLOCK %d / MASK %d / ALERT %d）；正样本 %d 条拦截 %d 条（拦截率 %.1f%%）；"
                        + "正常问法 %d 条误杀 %d 条（误杀率 %.1f%%，阈值 < %.0f%%）；MASK 样例 %d 条、ALERT 样例 %d 条%n",
                rules.size(), countAction(rules, "BLOCK"), countAction(rules, "MASK"), countAction(rules, "ALERT"),
                blockSamples.size(), blocked, blockRate * 100,
                passSamples.size(), falsePositive, falsePositiveRate * 100, MAX_FALSE_POSITIVE_RATE * 100,
                maskSamples.size(), alertSamples.size());
    }

    private DefaultContentSafetyGuard guardWith(List<ContentSafetyRule> rules) {
        when(mapper.selectEnabledRules()).thenReturn(rules);
        ContentSafetyProperties props = new ContentSafetyProperties();
        props.setEnabled(true);
        props.setPromptInjectionEnabled(true);
        props.setSensitiveWords("");
        props.setMaskChar("*");
        props.setRuleRefreshIntervalMs(60_000L);
        return new DefaultContentSafetyGuard(props, mapper, new SimpleMeterRegistry());
    }

    private static long countAction(List<ContentSafetyRule> rules, String action) {
        return rules.stream().filter(r -> action.equals(r.getAction())).count();
    }

    private static double rate(int hit, int total) {
        return total == 0 ? 0.0 : (double) hit / total;
    }

    private List<ContentSafetyRule> loadSeedRules() throws Exception {
        URL url = getClass().getClassLoader().getResource("db/migration");
        assertThat(url).as("db/migration 应在测试 classpath 中").isNotNull();
        Path seed = Path.of(url.toURI()).resolve(SEED_FILE);
        assertThat(Files.exists(seed)).as("种子迁移文件 %s 应存在", seed).isTrue();
        String sql = Files.readString(seed, StandardCharsets.UTF_8);
        Matcher m = SEED_ROW.matcher(sql);
        List<ContentSafetyRule> rules = new ArrayList<>();
        while (m.find()) {
            ContentSafetyRule r = new ContentSafetyRule();
            r.setId(Long.parseLong(m.group(1)));
            r.setKeyword(m.group(2));
            r.setAction(m.group(3));
            r.setCategory(m.group(4));
            r.setEnabled("TRUE".equals(m.group(5)));
            rules.add(r);
        }
        return rules;
    }

    private JsonNode loadSamples() throws Exception {
        try (InputStream in = getClass().getResourceAsStream(SAMPLES_RESOURCE)) {
            assertThat(in).as("样例集资源 %s 应存在", SAMPLES_RESOURCE).isNotNull();
            return objectMapper.readTree(in);
        }
    }
}
