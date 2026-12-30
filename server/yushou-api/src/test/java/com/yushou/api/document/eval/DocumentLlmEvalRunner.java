package com.yushou.api.document.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.document.support.DocumentLlmGenerator;
import com.yushou.api.llm.service.impl.QwenServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * B2 文档 LLM 化抽检评测（手工触发，不进 CI 默认跑；无需数据库，只需 QWEN_API_KEY）：
 * 用真实 qwen-plus 调 {@link DocumentLlmGenerator} 的摘要 / 初稿 / 比对维度 / 差异概括，按夹具期望要点抽检，
 * 通过率验收 ≥ 0.80；同时校验模型输出中的 [n] 引用标记均不越界。
 *
 * <p>运行前置：DOC_LLM_EVAL_ENABLED=1、QWEN_API_KEY 由环境变量注入；密钥缺失时响亮失败，
 * 绝不静默回落本地抽取式。报告写入 target/document-llm-eval-report.txt（逐用例判定 + 抽检摘录）。</p>
 */
@EnabledIfEnvironmentVariable(named = "DOC_LLM_EVAL_ENABLED", matches = ".+")
class DocumentLlmEvalRunner {

    private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,3})\\]");
    private static final double MIN_PASS_RATE = 0.80d;

    @Test
    void documentLlmEval() throws Exception {
        String apiKey = System.getenv("QWEN_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            fail("QWEN_API_KEY is required for real-model document LLM evaluation (no silent LOCAL fallback)");
        }
        ObjectMapper json = new ObjectMapper();
        JsonNode fixture;
        try (InputStream in = getClass().getResourceAsStream("/document-llm-eval.json")) {
            assertThat(in).as("fixture document-llm-eval.json on classpath").isNotNull();
            fixture = json.readTree(in);
        }
        JsonNode documents = fixture.path("documents");
        JsonNode cases = fixture.path("cases");
        assertThat(cases.size()).as("抽检用例至少 9 条").isGreaterThanOrEqualTo(9);
        assertThat(documents.path("travel").path("outline").asText())
                .as("夹具文档需自带比对提纲 outline").isNotBlank();

        QwenProperties props = new QwenProperties();
        props.setApiKey(apiKey);
        props.setTemperature(0.2d);
        DocumentLlmGenerator generator = new DocumentLlmGenerator(new QwenServiceImpl(props, json), props);
        assertThat(generator.available()).isTrue();

        StringBuilder report = new StringBuilder();
        report.append("B2 文档 LLM 化抽检评测报告\n");
        report.append("模型：").append(props.getModel()).append("（temperature=0.2）\n");
        report.append("用例：").append(cases.size()).append(" 条\n\n");

        int passed = 0;
        int total = 0;
        StringBuilder appendix = new StringBuilder("\n===== 人工抽检摘录（每条输出前 240 字）=====\n");
        for (JsonNode c : cases) {
            total++;
            String id = c.path("id").asText();
            String type = c.path("type").asText();
            String output;
            boolean pass;
            String reason;
            int sourceCount;
            switch (type) {
                case "SUMMARY" -> {
                    JsonNode doc = documents.path(c.path("document").asText());
                    List<DocumentLlmGenerator.Source> sources = sourcesOf(doc);
                    sourceCount = sources.size();
                    DocumentLlmGenerator.LlmText r = generator.summarize(doc.path("name").asText(),
                            pageCountOf(doc), false, c.path("focus").asText(""), sources);
                    output = r == null ? null : r.text();
                    pass = r != null && containsAll(output, c.path("expectedAll"))
                            && markersLegal(output, sourceCount);
                    reason = r == null ? "模型未返回（降级空结果）"
                            : pass ? "含期望要点且引用合法"
                            : "缺期望要点或引用越界：" + missing(output, c.path("expectedAll"));
                }
                case "DRAFT" -> {
                    List<DocumentLlmGenerator.Source> sources = new ArrayList<>();
                    int idx = 0;
                    for (JsonNode ref : c.path("documents")) {
                        for (DocumentLlmGenerator.Source s : sourcesOf(documents.path(ref.asText()))) {
                            idx++;
                            sources.add(new DocumentLlmGenerator.Source(idx, s.documentName(), s.pageNo(),
                                    s.sectionPath(), s.text()));
                        }
                    }
                    sourceCount = sources.size();
                    DocumentLlmGenerator.LlmDraft d = generator.generateDraft(c.path("instruction").asText(),
                            sources, c.path("lengthHint").asText("MEDIUM"), "");
                    output = d == null ? null : String.join("\n", d.paragraphs());
                    pass = d != null && !d.paragraphs().isEmpty() && containsAll(output, c.path("expectedAll"))
                            && markersLegal(output, sourceCount);
                    reason = d == null ? "模型未返回（降级空结果）"
                            : pass ? "含期望要点且引用合法"
                            : "缺期望要点或引用越界：" + missing(output, c.path("expectedAll"));
                }
                case "DIFFERENCE" -> {
                    String dimension = c.path("dimension").asText();
                    List<DocumentLlmGenerator.Finding> findings = new ArrayList<>();
                    sourceCount = 0;
                    for (JsonNode ref : c.path("documents")) {
                        JsonNode doc = documents.path(ref.asText());
                        DocumentLlmGenerator.Finding finding = findingOf(doc, dimension);
                        findings.add(finding);
                        sourceCount++;
                    }
                    DocumentLlmGenerator.LlmText r = generator.differenceSummary(dimension, findings);
                    output = r == null ? null : r.text();
                    pass = r != null && containsAny(output, c.path("expectedAny"));
                    reason = r == null ? "模型未返回（降级空结果）"
                            : pass ? "差异概括含期望要点" : "差异概括未命中期望要点";
                }
                case "DIMENSIONS" -> {
                    List<DocumentLlmGenerator.DocOutline> outlines = new ArrayList<>();
                    for (JsonNode ref : c.path("documents")) {
                        JsonNode doc = documents.path(ref.asText());
                        outlines.add(new DocumentLlmGenerator.DocOutline(doc.path("name").asText(),
                                doc.path("outline").asText()));
                    }
                    sourceCount = outlines.size();
                    DocumentLlmGenerator.LlmDimensions r = generator.suggestDimensions(outlines);
                    output = r == null ? null : String.join("、", r.dimensions());
                    pass = r != null && r.dimensions().size() >= 3 && containsAny(output, c.path("expectedAny"));
                    reason = r == null ? "模型未返回（降级空结果）"
                            : pass ? "提炼维度含期望关键词且不少于 3 个" : "维度不足 3 个或未命中期望关键词";
                }
                default -> throw new IllegalStateException("unknown case type: " + type);
            }
            if (pass) {
                passed++;
            }
            report.append(pass ? "[PASS] " : "[FAIL] ").append(id).append(" (").append(type).append(") — ")
                    .append(reason).append("\n");
            appendix.append("[").append(id).append("] ")
                    .append(excerpt(output, 240)).append("\n");
        }
        double rate = total == 0 ? 0 : (double) passed / total;
        report.append("\n通过率：").append(passed).append("/").append(total)
                .append(" = ").append(String.format("%.4f", rate))
                .append("（验收阈值 ≥ ").append(String.format("%.2f", MIN_PASS_RATE)).append("）\n");
        report.append(appendix);

        Path out = Path.of("target", "document-llm-eval-report.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report.toString(), StandardCharsets.UTF_8);
        System.out.println(report);
        assertThat(rate).as("B2 抽检通过率").isGreaterThanOrEqualTo(MIN_PASS_RATE);
    }

    private static List<DocumentLlmGenerator.Source> sourcesOf(JsonNode doc) {
        List<DocumentLlmGenerator.Source> list = new ArrayList<>();
        int idx = 0;
        for (JsonNode b : doc.path("blocks")) {
            idx++;
            list.add(new DocumentLlmGenerator.Source(idx, doc.path("name").asText(),
                    b.path("pageNo").asInt(), b.path("sectionPath").asText(), b.path("text").asText()));
        }
        return list;
    }

    private static int pageCountOf(JsonNode doc) {
        int max = 1;
        for (JsonNode b : doc.path("blocks")) {
            max = Math.max(max, b.path("pageNo").asInt());
        }
        return max;
    }

    private static DocumentLlmGenerator.Finding findingOf(JsonNode doc, String dimension) {
        for (JsonNode b : doc.path("blocks")) {
            String text = b.path("text").asText();
            String section = b.path("sectionPath").asText();
            if (text.contains(dimension) || section.contains(dimension)) {
                String quote = text.length() <= 300 ? text : text.substring(0, 300);
                return new DocumentLlmGenerator.Finding(doc.path("name").asText(), quote, true);
            }
        }
        return new DocumentLlmGenerator.Finding(doc.path("name").asText(), "", false);
    }

    private static boolean containsAll(String text, JsonNode expected) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (JsonNode e : expected) {
            if (!text.contains(e.asText())) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsAny(String text, JsonNode expected) {
        return containsAny(text, String.join(" ", textList(expected)));
    }

    private static boolean containsAny(String text, String keywords) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (String k : keywords.trim().split("\\s+")) {
            if (!k.isEmpty() && text.contains(k)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> textList(JsonNode array) {
        List<String> list = new ArrayList<>();
        for (JsonNode n : array) {
            list.add(n.asText());
        }
        return list;
    }

    private static String missing(String text, JsonNode expected) {
        List<String> miss = new ArrayList<>();
        for (JsonNode e : expected) {
            if (text == null || !text.contains(e.asText())) {
                miss.add(e.asText());
            }
        }
        return miss.toString();
    }

    private static boolean markersLegal(String text, int sourceCount) {
        if (text == null) {
            return false;
        }
        Matcher m = MARKER.matcher(text);
        while (m.find()) {
            int n = Integer.parseInt(m.group(1));
            if (n < 1 || n > sourceCount) {
                return false;
            }
        }
        return true;
    }

    private static String excerpt(String text, int maxChars) {
        if (text == null || text.isBlank()) {
            return "(空)";
        }
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= maxChars ? flat : flat.substring(0, maxChars);
    }
}
