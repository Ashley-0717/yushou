package com.yushou.api.conversation.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.conversation.support.KnowledgeQaGenerator;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.api.llm.service.impl.QwenServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * A3 知识问答生成段评测（手工触发，不进 CI 默认跑；无需数据库，只需 QWEN_API_KEY）：
 * 用真实 qwen-plus 调 {@link KnowledgeQaGenerator#generate}，考察三率：
 * <ul>
 *   <li>可答通过率：answerMode=QWEN 且 citations 非空 且回答含至少一个合法 [n]（验收 ≥ 0.90）；</li>
 *   <li>不可答拒答率：citations 为空 且回答以「资料不足」开头（验收 ≥ 0.80）；</li>
 *   <li>引用标记合法率：回答中所有 [n] 均在引用编号范围内（验收 = 1.0）。</li>
 * </ul>
 *
 * <p>运行前置（详见工作区《A3-评测运行手册.md》）：QA_EVAL_ENABLED=1、QWEN_API_KEY 由环境变量注入；
 * 密钥缺失时响亮失败，绝不静默跳过真实模型。温度仅在评测实例上设为 0.2，不改全局配置。
 * 报告写入 target/kb-qa-generation-eval-report.txt（逐用例判定 + 三率 + 人工抽检摘录）。</p>
 */
@EnabledIfEnvironmentVariable(named = "QA_EVAL_ENABLED", matches = ".+")
class KbQaGenerationEvalRunner {

    private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,3})\\]");
    private static final double MIN_ANSWERABLE_RATE = 0.90d;
    private static final double MIN_REFUSAL_RATE = 0.80d;

    @Test
    void generationMetrics() throws Exception {
        String apiKey = System.getenv("QWEN_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            fail("QWEN_API_KEY is required for real-model generation evaluation (no silent LOCAL fallback)");
        }
        ObjectMapper json = new ObjectMapper();
        JsonNode fixture;
        try (InputStream in = getClass().getResourceAsStream("/kb-qa-generation-eval.json")) {
            assertThat(in).as("fixture kb-qa-generation-eval.json on classpath").isNotNull();
            fixture = json.readTree(in);
        }
        JsonNode cases = fixture.path("cases");
        int answerableTotal = 0;
        int unanswerableTotal = 0;
        for (JsonNode c : cases) {
            if (c.path("answerable").asBoolean()) {
                answerableTotal++;
            } else {
                unanswerableTotal++;
            }
        }
        assertThat(answerableTotal).as("可答用例至少 12 条").isGreaterThanOrEqualTo(12);
        assertThat(unanswerableTotal).as("不可答用例至少 8 条").isGreaterThanOrEqualTo(8);

        QwenProperties props = new QwenProperties();
        props.setApiKey(apiKey);
        props.setTemperature(0.2d);
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(new QwenServiceImpl(props, json), props);

        StringBuilder report = new StringBuilder();
        report.append("A3 知识问答生成段评测报告\n");
        report.append("模型：").append(props.getModel()).append("（temperature=0.2）\n");
        report.append("用例：").append(cases.size()).append(" 条（可答 ").append(answerableTotal)
                .append(" 条 / 不可答 ").append(unanswerableTotal).append(" 条）\n\n");

        int answerablePass = 0;
        int unanswerablePass = 0;
        int markerLegalCount = 0;
        StringBuilder appendix = new StringBuilder("\n===== 人工抽检摘录（每条回答前 240 字）=====\n");
        for (JsonNode c : cases) {
            String id = c.path("id").asText();
            String query = c.path("query").asText();
            boolean answerable = c.path("answerable").asBoolean();
            List<SearchChunk> chunks = toChunks(c.path("contexts"));
            KnowledgeQaGenerator.QaResult r = generator.generate(query, chunks);
            int citationCount = r.citations() == null ? 0 : r.citations().size();
            String content = r.content() == null ? "" : r.content();
            // 标记统计只取正文（参考来源块自身含 [i]，计入会掩盖正文标记被误删）
            String body = bodyOf(content);
            boolean markerLegal = markersLegal(body, citationCount);
            int markerCount = countMarkers(body);
            if (markerLegal) {
                markerLegalCount++;
            }
            boolean pass;
            String reason;
            if (answerable) {
                pass = "QWEN".equals(r.answerMode()) && citationCount > 0 && markerLegal && markerCount > 0;
                reason = pass ? "QWEN 且含合法引用" : "未满足：QWEN+非空引用+合法[n]（mode=" + r.answerMode()
                        + ", citations=" + citationCount + ", markers=" + markerCount + ", legal=" + markerLegal + "）";
                if (pass) {
                    answerablePass++;
                }
            } else {
                pass = citationCount == 0 && content.trim().startsWith(KnowledgeQaGenerator.REFUSAL_PREFIX);
                reason = pass ? "已按资料不足拒答" : "未拒答：mode=" + r.answerMode() + ", citations=" + citationCount;
                if (pass) {
                    unanswerablePass++;
                }
            }
            report.append(String.format("%s [%s] mode=%s model=%s citations=%d markers=%d legal=%s | %s%n   %s%n",
                    id, pass ? "PASS" : "FAIL", r.answerMode(), r.modelName(), citationCount, markerCount,
                    markerLegal ? "Y" : "N", query, reason));
            appendix.append(id).append(" | ").append(oneLine(content, 240)).append('\n');
        }

        double answerableRate = answerableTotal == 0 ? 0d : (double) answerablePass / answerableTotal;
        double refusalRate = unanswerableTotal == 0 ? 0d : (double) unanswerablePass / unanswerableTotal;
        double markerLegalRate = cases.size() == 0 ? 0d : (double) markerLegalCount / cases.size();
        boolean allPass = answerableRate >= MIN_ANSWERABLE_RATE
                && refusalRate >= MIN_REFUSAL_RATE
                && markerLegalRate >= 1.0d;
        report.append('\n').append(String.format("可答通过率：%d/%d = %.4f（验收 ≥ %.2f）%n",
                answerablePass, answerableTotal, answerableRate, MIN_ANSWERABLE_RATE));
        report.append(String.format("不可答拒答率：%d/%d = %.4f（验收 ≥ %.2f）%n",
                unanswerablePass, unanswerableTotal, refusalRate, MIN_REFUSAL_RATE));
        report.append(String.format("引用标记合法率：%d/%d = %.4f（验收 = 1.00）%n",
                markerLegalCount, cases.size(), markerLegalRate));
        report.append("总判定：").append(allPass ? "达标" : "未达标").append('\n');
        report.append(appendix);

        Path out = Path.of("target", "kb-qa-generation-eval-report.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report.toString(), StandardCharsets.UTF_8);
        System.out.println(report);
        System.out.println("报告已写入: " + out.toAbsolutePath());

        assertThat(answerableRate).as("可答通过率须 ≥ 0.90，详见 " + out.toAbsolutePath())
                .isGreaterThanOrEqualTo(MIN_ANSWERABLE_RATE);
        assertThat(refusalRate).as("不可答拒答率须 ≥ 0.80，详见 " + out.toAbsolutePath())
                .isGreaterThanOrEqualTo(MIN_REFUSAL_RATE);
        assertThat(markerLegalRate).as("引用标记合法率须 = 1.0，详见 " + out.toAbsolutePath())
                .isEqualTo(1.0d);
    }

    private static List<SearchChunk> toChunks(JsonNode contexts) {
        List<SearchChunk> chunks = new ArrayList<>();
        int i = 1;
        for (JsonNode ctx : contexts) {
            chunks.add(new SearchChunk(
                    "c" + i,
                    "d" + i,
                    ctx.path("documentName").asText(),
                    ctx.path("pageNo").asInt(),
                    ctx.path("sectionPath").asText(),
                    ctx.path("quote").asText(),
                    "0.9",
                    "2026-01-01",
                    "L2",
                    "2026-01-02"));
            i++;
        }
        return chunks;
    }

    /** 正文部分：去掉由引用拼装的「参考来源」块（块内 [i] 不属于模型输出标记）。 */
    private static String bodyOf(String content) {
        int idx = content.indexOf("\n\n参考来源");
        return idx >= 0 ? content.substring(0, idx) : content;
    }

    private static boolean markersLegal(String content, int citationCount) {
        Matcher m = MARKER.matcher(content);
        while (m.find()) {
            int n = Integer.parseInt(m.group(1));
            if (n < 1 || n > citationCount) {
                return false;
            }
        }
        return true;
    }

    private static int countMarkers(String content) {
        Matcher m = MARKER.matcher(content);
        int count = 0;
        while (m.find()) {
            count++;
        }
        return count;
    }

    private static String oneLine(String text, int max) {
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() <= max ? normalized : normalized.substring(0, max);
    }
}