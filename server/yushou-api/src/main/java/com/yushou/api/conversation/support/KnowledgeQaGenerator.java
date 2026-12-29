package com.yushou.api.conversation.support;

import com.yushou.api.config.QwenProperties;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A3 知识问答 LLM 生成段：把已排序的知识库切片转成「带引用的回答」。
 *
 * <p>职责：引用组装 → 提示词 → QwenService.chat → [n] 引用校验（越界序号剥离）
 * → 拒答边界（「资料不足」开头时 citations 置空）→ 参考来源拼装。
 *
 * <p>降级口径与任务中心一致：无密钥、模型调用失败或空回复时回落本地抽取式文本（LOCAL），
 * 消息不失败。密钥只经 QwenProperties 注入请求头，绝不进入日志。
 */
@Component
public class KnowledgeQaGenerator {

    /** 本地抽取式兜底模型标识（与历史消息 modelName 口径一致）。 */
    public static final String LOCAL_MODEL = "local-extractive-1.0";

    /** 拒答契约前缀：资料不足时模型回复必须以这四个字开头。 */
    public static final String REFUSAL_PREFIX = "资料不足";

    private static final Logger log = LoggerFactory.getLogger(KnowledgeQaGenerator.class);
    private static final int QUOTE_CHARS = 200;
    private static final int MODEL_INPUT_CHARS = 12000;
    private static final int MODEL_NAME_CHARS = 64;
    private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,3})\\]");
    private static final String SYSTEM_PROMPT = "你是企业知识库问答助手。只能依据给定资料回答，不得编造；"
            + "引用资料时在相应句末用半角 [序号] 标注，序号必须来自给定资料，不得自创；"
            + "资料不足以回答时，回复必须以「资料不足」四个字开头并简述缺什么，不要猜测。请用中文简洁回答。";

    private final QwenService qwenService;
    private final QwenProperties qwenProperties;

    @Autowired
    public KnowledgeQaGenerator(QwenService qwenService, QwenProperties qwenProperties) {
        this.qwenService = qwenService;
        this.qwenProperties = qwenProperties;
    }

    /**
     * 生成带引用的回答。ranked 为检索过滤排序后的切片（调用方保证非空）。
     * 模型不可用/失败/空回复时回落抽取式 LOCAL 结果，不抛异常。
     */
    public QaResult generate(String query, List<SearchChunk> ranked) {
        List<SearchChunk> chunks = ranked == null ? List.of() : ranked;
        List<Map<String, Object>> citations = buildCitations(chunks);
        if (qwenService != null && qwenProperties != null && StringUtils.hasText(qwenProperties.getApiKey())) {
            try {
                String context = buildContext(chunks, citations);
                List<Map<String, Object>> messages = List.of(
                        Map.of("role", "system", "content", SYSTEM_PROMPT),
                        Map.of("role", "user", "content",
                                "问题：" + query + "\n\n资料：\n" + truncate(context, MODEL_INPUT_CHARS)));
                QwenChatResult result = qwenService.chat(messages);
                String reply = result == null ? null : result.reply();
                if (StringUtils.hasText(reply)) {
                    String trimmed = reply.trim();
                    String modelName = modelNameOf(result);
                    if (trimmed.startsWith(REFUSAL_PREFIX)) {
                        return new QaResult(trimmed, List.of(), modelName, "QWEN");
                    }
                    String validated = stripInvalidMarkers(trimmed, citations.size());
                    return new QaResult(validated + sourcesBlock(citations), citations, modelName, "QWEN");
                }
            } catch (Exception e) {
                // 只记异常类名与 message，不含密钥与提示词
                log.warn("knowledge qa model call failed, fallback to extractive: {}: {}",
                        e.getClass().getSimpleName(), e.getMessage());
            }
        }
        return new QaResult(extractiveText(chunks, citations), citations, LOCAL_MODEL, "LOCAL");
    }

    /** 引用 map 键序与 9.5 现状一致；quote 空白归一后截断 200 字。 */
    private static List<Map<String, Object>> buildCitations(List<SearchChunk> chunks) {
        List<Map<String, Object>> citations = new ArrayList<>();
        int index = 1;
        for (SearchChunk chunk : chunks) {
            Map<String, Object> citation = new LinkedHashMap<>();
            citation.put("index", index);
            citation.put("documentId", nullToEmpty(chunk.documentId()));
            citation.put("documentName", nullToEmpty(chunk.documentName()));
            citation.put("chunkId", nullToEmpty(chunk.chunkId()));
            citation.put("pageNo", chunk.pageNo());
            citation.put("sectionPath", nullToEmpty(chunk.sectionPath()));
            citation.put("quote", truncate(normalizeSpace(chunk.content()), QUOTE_CHARS));
            citation.put("effectiveDate", nullToEmpty(chunk.effectiveDate()));
            citations.add(citation);
            index++;
        }
        return citations;
    }

    /** 提示词资料区：每行 "[i] 《name》第 p 页：quote"。 */
    private static String buildContext(List<SearchChunk> chunks, List<Map<String, Object>> citations) {
        StringBuilder context = new StringBuilder();
        for (int i = 0; i < chunks.size(); i++) {
            SearchChunk chunk = chunks.get(i);
            context.append("[").append(i + 1).append("] 《")
                    .append(nullToEmpty(chunk.documentName())).append("》第 ")
                    .append(chunk.pageNo()).append(" 页：")
                    .append(citations.get(i).get("quote")).append("\n");
        }
        return context.toString();
    }

    /** 抽取式兜底文本：与历史 buildKnowledgeAnswer 输出逐字一致。 */
    private static String extractiveText(List<SearchChunk> chunks, List<Map<String, Object>> citations) {
        StringBuilder sb = new StringBuilder("根据知识库检索结果，整理如下：\n");
        for (int i = 0; i < chunks.size(); i++) {
            SearchChunk chunk = chunks.get(i);
            String section = normalizeSpace(chunk.sectionPath());
            sb.append(i + 1).append(". ").append(citations.get(i).get("quote"))
                    .append("（来源：《").append(nullToEmpty(chunk.documentName())).append("》第 ")
                    .append(chunk.pageNo()).append(" 页")
                    .append(section.isEmpty() ? "" : " " + section)
                    .append(" [").append(i + 1).append("]）\n");
        }
        sb.append("\n以上内容均来自你可访问的知识库文档，请以原文为准。");
        return sb.toString();
    }

    /** 越界引用序号整段剥离，合法标记保留。 */
    private static String stripInvalidMarkers(String text, int citationCount) {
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

    /** 参考来源拼装：与任务中心同格式。 */
    private static String sourcesBlock(List<Map<String, Object>> citations) {
        StringBuilder sb = new StringBuilder("\n\n参考来源：\n");
        for (Map<String, Object> citation : citations) {
            sb.append("[").append(citation.get("index")).append("] 《")
                    .append(citation.get("documentName")).append("》");
            String page = String.valueOf(citation.get("pageNo"));
            if (StringUtils.hasText(page) && !"0".equals(page)) {
                sb.append(" 第 ").append(page).append(" 页");
            }
            String section = String.valueOf(citation.get("sectionPath"));
            if (StringUtils.hasText(section)) {
                sb.append(" ").append(section);
            }
            sb.append("\n");
        }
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

    private static String normalizeSpace(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s+", " ").trim();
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

    /**
     * 生成结果。
     *
     * @param content    回答全文（含参考来源；拒答时为拒答文案）
     * @param citations  引用列表（拒答时为空）
     * @param modelName  实际模型标识（LOCAL 时为 local-extractive-1.0）
     * @param answerMode QWEN / LOCAL
     */
    public record QaResult(String content, List<Map<String, Object>> citations, String modelName, String answerMode) {
    }
}