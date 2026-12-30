package com.yushou.api.document.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * B2 文档 AI 任务 LLM 生成器：8.6 生成摘要、8.7 多文档比对、8.8 生成文档初稿。
 *
 * <p>职责：提示词约束 → QwenService.chat → [n] 引用校验（越界序号剥离）。
 * 与 {@code KnowledgeQaGenerator} 同一降级口径：无密钥、模型调用失败、空回复或结果不可解析时
 * 返回 {@code null}，由调用方回落本地抽取式实现（answerMode=LOCAL），任务不失败；
 * 密钥只经 QwenProperties 注入请求头，绝不进入日志或提示词。
 *
 * <p>可追溯性约束：模型只能依据调用方给出的资料陈述事实，引用标记只允许指向给定资料序号；
 * 越界 [n] 一律剥离；比对维度/差异概括只做基于摘录的归纳，不虚构原文。
 */
@Component
public class DocumentLlmGenerator {

    /** 本地抽取式兜底模型标识（与历史任务输出口径一致）。 */
    public static final String LOCAL_MODEL = "local-extractive-1.0";

    private static final Logger log = LoggerFactory.getLogger(DocumentLlmGenerator.class);
    private static final int MODEL_INPUT_CHARS = 12_000;
    private static final int MODEL_NAME_CHARS = 64;
    private static final int MAX_SUGGESTED_DIMENSIONS = 5;
    private static final int MAX_DIMENSION_CHARS = 50;
    private static final int MAX_PARAGRAPHS = 60;
    private static final int MAX_PARAGRAPH_CHARS = 2_000;
    private static final int MAX_SOURCE_CHARS = 1_500;
    private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,3})\\]");
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String SUMMARY_SYSTEM_PROMPT = "你是企业文档摘要助手。只能依据给定资料生成摘要，不得编造；"
            + "引用资料时在相应句末用半角 [序号] 标注，序号必须来自给定资料，不得自创；"
            + "资料未提及的内容不要猜测。请用中文输出结构化摘要，包含：文档概况、主要内容要点、需关注事项/风险（如有）；"
            + "若指定了关注点，须重点回答该关注点。不要输出「参考来源」列表。";

    private static final String DRAFT_SYSTEM_PROMPT = "你是企业公文写作助手。请根据写作指令与给定参考资料，用中文撰写正式文档初稿。"
            + "只能依据给定资料陈述事实，不得编造；引用参考资料时在相应句末用半角 [序号] 标注，序号必须来自给定资料，不得自创；"
            + "资料未覆盖的具体事实、数据、金额、时间或责任人请写「待补充」，不要虚构；"
            + "不要使用 Markdown 标记（不要 #、**、- 等符号）；每个自然段单独一行；标题单独一行。";

    private static final String DIMENSION_SYSTEM_PROMPT = "你是企业文档分析助手。请根据多份文档的标题与片段，"
            + "提炼 3~5 个适合做多文档对比的关键维度，每个维度为简短名词短语（不超过 20 字）。"
            + "只输出 JSON 字符串数组，例如 [\"付款条件\",\"违约责任\"]，不要输出任何解释。";

    private static final String DIFFERENCE_SYSTEM_PROMPT = "你是企业文档比对助手。请只用一句中文（不超过 80 字）"
            + "概括各文档在指定维度上的差异或缺失情况；只能依据给定摘录，不得编造；只输出这一句话。";

    private final QwenService qwenService;
    private final QwenProperties qwenProperties;

    @Autowired
    public DocumentLlmGenerator(QwenService qwenService, QwenProperties qwenProperties) {
        this.qwenService = qwenService;
        this.qwenProperties = qwenProperties;
    }

    /** 模型网关可用：服务与配置存在且已配置 API Key。 */
    public boolean available() {
        return qwenService != null && qwenProperties != null && StringUtils.hasText(qwenProperties.getApiKey());
    }

    /**
     * 8.6 摘要生成：sources 为送入模型的原文摘录（序号即引用序号）。
     * 返回 null 表示降级为本地抽取式摘要。
     */
    public LlmText summarize(String docName, int pageCount, boolean ocrUsed, String focus, List<Source> sources) {
        if (!available() || sources == null || sources.isEmpty()) {
            return null;
        }
        StringBuilder user = new StringBuilder();
        user.append("文档名称：").append(nullToEmpty(docName)).append("\n");
        user.append("页数：").append(pageCount > 0 ? pageCount : 1).append("\n");
        if (ocrUsed) {
            user.append("提示：原文含扫描件/图片页，OCR 识别置信度可能较低，请在摘要中提醒人工核对原文。\n");
        }
        user.append("关注点：").append(StringUtils.hasText(focus) ? focus : "（未指定，按文档整体生成）").append("\n\n");
        user.append("资料：\n");
        appendSources(user, sources);
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", SUMMARY_SYSTEM_PROMPT),
                Map.of("role", "user", "content", truncate(user.toString(), MODEL_INPUT_CHARS)));
        return callText(messages, sources.size());
    }

    /**
     * 8.8 文档初稿生成：sources 为参考文档摘录（序号即引用序号，可为空）。
     * 返回 null 表示降级为本地模板化初稿。
     */
    public LlmDraft generateDraft(String instruction, List<Source> sources, String lengthHint, String templateId) {
        if (!available()) {
            return null;
        }
        List<Source> safeSources = sources == null ? List.of() : sources;
        StringBuilder user = new StringBuilder();
        user.append("写作指令：").append(nullToEmpty(instruction)).append("\n");
        user.append("篇幅要求：").append(lengthHintText(lengthHint)).append("\n");
        if (StringUtils.hasText(templateId)) {
            user.append("模板：").append(templateId).append("\n");
        }
        user.append("\n参考资料：\n");
        if (safeSources.isEmpty()) {
            user.append("（未提供参考资料：仅依据写作指令撰写框架性初稿，具体事实、数据、时间与责任人一律标注「待补充」，不得编造）\n");
        } else {
            appendSources(user, safeSources);
        }
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", DRAFT_SYSTEM_PROMPT),
                Map.of("role", "user", "content", truncate(user.toString(), MODEL_INPUT_CHARS)));
        try {
            QwenChatResult result = qwenService.chat(messages);
            String reply = result == null ? null : result.reply();
            if (!StringUtils.hasText(reply)) {
                return null;
            }
            String validated = stripInvalidMarkers(reply.trim(), safeSources.size());
            List<String> paragraphs = paragraphsOf(stripBoldMarkers(validated));
            if (paragraphs.isEmpty()) {
                return null;
            }
            return new LlmDraft(paragraphs, modelNameOf(result));
        } catch (Exception e) {
            log.warn("document draft model call failed, fallback to local: {}: {}",
                    e.getClass().getSimpleName(), e.getMessage());
            return null;
        }
    }

    /**
     * 8.7 未指定比对维度时由模型提取要点维度（3~5 个，≤50 字）。
     * 返回 null 表示降级为本地标题维度/「主要内容」兜底。
     */
    public LlmDimensions suggestDimensions(List<DocOutline> docs) {
        if (!available() || docs == null || docs.isEmpty()) {
            return null;
        }
        StringBuilder user = new StringBuilder();
        for (DocOutline doc : docs) {
            user.append("《").append(nullToEmpty(doc.documentName())).append("》\n")
                    .append(nullToEmpty(doc.outline())).append("\n\n");
        }
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", DIMENSION_SYSTEM_PROMPT),
                Map.of("role", "user", "content", truncate(user.toString(), MODEL_INPUT_CHARS)));
        try {
            QwenChatResult result = qwenService.chat(messages);
            String reply = result == null ? null : result.reply();
            if (!StringUtils.hasText(reply)) {
                return null;
            }
            List<String> dims = parseDimensionArray(reply);
            if (dims.isEmpty()) {
                return null;
            }
            return new LlmDimensions(dims, modelNameOf(result));
        } catch (Exception e) {
            log.warn("document dimension model call failed, fallback to local: {}: {}",
                    e.getClass().getSimpleName(), e.getMessage());
            return null;
        }
    }

    /**
     * 8.7 单维度差异一句话概括（基于各文档摘录，≤80 字）。
     * 返回 null 表示降级为本地规则化差异说明。
     */
    public LlmText differenceSummary(String dimension, List<Finding> findings) {
        if (!available() || findings == null || findings.isEmpty()) {
            return null;
        }
        StringBuilder user = new StringBuilder();
        user.append("比对维度：").append(nullToEmpty(dimension)).append("\n");
        user.append("各文档摘录：\n");
        for (Finding finding : findings) {
            user.append("《").append(nullToEmpty(finding.documentName())).append("》：");
            if (finding.matched() && StringUtils.hasText(finding.quote())) {
                user.append(truncate(finding.quote(), 300));
            } else {
                user.append("（未提及该维度）");
            }
            user.append("\n");
        }
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", DIFFERENCE_SYSTEM_PROMPT),
                Map.of("role", "user", "content", truncate(user.toString(), MODEL_INPUT_CHARS)));
        try {
            QwenChatResult result = qwenService.chat(messages);
            String reply = result == null ? null : result.reply();
            if (!StringUtils.hasText(reply)) {
                return null;
            }
            String line = firstLine(reply);
            if (!StringUtils.hasText(line)) {
                return null;
            }
            return new LlmText(truncate(line, 200), modelNameOf(result));
        } catch (Exception e) {
            log.warn("document difference model call failed, fallback to local: {}: {}",
                    e.getClass().getSimpleName(), e.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------------ 内部辅助

    private LlmText callText(List<Map<String, Object>> messages, int citationCount) {
        try {
            QwenChatResult result = qwenService.chat(messages);
            String reply = result == null ? null : result.reply();
            if (!StringUtils.hasText(reply)) {
                return null;
            }
            String validated = stripBoldMarkers(stripInvalidMarkers(reply.trim(), citationCount));
            if (!StringUtils.hasText(validated)) {
                return null;
            }
            return new LlmText(validated, modelNameOf(result));
        } catch (Exception e) {
            log.warn("document summary model call failed, fallback to local: {}: {}",
                    e.getClass().getSimpleName(), e.getMessage());
            return null;
        }
    }

    private static void appendSources(StringBuilder sb, List<Source> sources) {
        for (Source source : sources) {
            sb.append("[").append(source.index()).append("] 《")
                    .append(nullToEmpty(source.documentName())).append("》第 ")
                    .append(source.pageNo()).append(" 页");
            if (StringUtils.hasText(source.sectionPath())) {
                sb.append(" ").append(source.sectionPath());
            }
            sb.append("：").append(truncate(source.text(), MAX_SOURCE_CHARS)).append("\n");
        }
    }

    /** 维度 JSON 数组解析：兼容 ```json 代码块与前后解释文字；去重、去空、截断超长。 */
    private static List<String> parseDimensionArray(String reply) {
        String text = reply.trim();
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return List.of();
        }
        JsonNode root;
        try {
            root = JSON.readTree(text.substring(start, end + 1));
        } catch (Exception e) {
            return List.of();
        }
        if (root == null || !root.isArray()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode node : root) {
            if (!node.isTextual()) {
                continue;
            }
            String value = node.asText() == null ? "" : node.asText().trim();
            if (value.isEmpty()) {
                continue;
            }
            if (value.length() > MAX_DIMENSION_CHARS) {
                value = value.substring(0, MAX_DIMENSION_CHARS);
            }
            seen.add(value);
            if (seen.size() >= MAX_SUGGESTED_DIMENSIONS) {
                break;
            }
        }
        return new ArrayList<>(seen);
    }

    private static List<String> paragraphsOf(String text) {
        List<String> paragraphs = new ArrayList<>();
        if (!StringUtils.hasText(text)) {
            return paragraphs;
        }
        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            // 模型偶尔仍会带 Markdown 标记：去掉行首 # 与列表符，降低渲染噪音
            line = line.replaceFirst("^#+\\s*", "");
            line = line.replaceFirst("^[-*•]\\s+", "");
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.length() > MAX_PARAGRAPH_CHARS) {
                line = line.substring(0, MAX_PARAGRAPH_CHARS);
            }
            paragraphs.add(line);
            if (paragraphs.size() >= MAX_PARAGRAPHS) {
                break;
            }
        }
        return paragraphs;
    }

    private static String firstLine(String text) {
        for (String line : text.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return trimmed;
            }
        }
        return "";
    }

    private static String lengthHintText(String lengthHint) {
        if ("SHORT".equals(lengthHint)) {
            return "简短（约 300~500 字，突出核心结论）";
        }
        if ("LONG".equals(lengthHint)) {
            return "详尽（约 1200 字以上，分段充分展开并给出实施建议）";
        }
        return "中等（约 600~900 字）";
    }

    /** 去掉模型偶发的 Markdown 加粗标记，避免纯文本摘要/初稿里出现 ** 噪音。 */
    private static String stripBoldMarkers(String text) {
        return text == null ? "" : text.replace("**", "");
    }

    /** 越界引用序号整段剥离，合法标记保留。 */
    static String stripInvalidMarkers(String text, int citationCount) {
        Matcher matcher = MARKER.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            int n = Integer.parseInt(matcher.group(1));
            if (n >= 1 && n <= citationCount) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group()));
            } else {
                matcher.appendReplacement(sb, "");
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /** 实际模型名真值：供应商返回优先，空则回填配置模型；截断 64 防 DB 溢出。 */
    private String modelNameOf(QwenChatResult result) {
        String model = result.model();
        if (!StringUtils.hasText(model)) {
            model = qwenProperties.getModel();
        }
        String name = nullToEmpty(model);
        return name.length() <= MODEL_NAME_CHARS ? name : name.substring(0, MODEL_NAME_CHARS);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String v = value.strip();
        return v.length() <= max ? v : v.substring(0, max);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 送入模型的原文摘录（index 即引用序号，1 起）。 */
    public record Source(int index, String documentName, int pageNo, String sectionPath, String text) {
    }

    /** 比对发放维度的文档提纲（标题 + 少量片段）。 */
    public record DocOutline(String documentName, String outline) {
    }

    /** 比对单维度单文档的摘录结果。 */
    public record Finding(String documentName, String quote, boolean matched) {
    }

    /** 文本生成结果（摘要/差异概括）。 */
    public record LlmText(String text, String modelName) {
    }

    /** 初稿生成结果（逐段文本）。 */
    public record LlmDraft(List<String> paragraphs, String modelName) {
    }

    /** 自动提炼的比对维度。 */
    public record LlmDimensions(List<String> dimensions, String modelName) {
    }
}
