package com.yushou.api.supervisor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.api.safety.ContentSafetyBlockedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 模型分类器：让 Qwen 只输出固定格式的 JSON（结构化输出），本类负责解析与校验。
 *
 * <p>模型不可用（无密钥、超时、熔断、返回格式/枚举不对）时返回 null，由
 * {@link SupervisorRouter} 走规则兜底；日志只记原因类型，不记用户正文与提示词。
 */
@Component
public class QwenIntentClassifier implements IntentClassifier {

    private static final Logger log = LoggerFactory.getLogger(QwenIntentClassifier.class);

    private static final String SYSTEM_PROMPT = """
            你是企业办公助手的「总调度」，只判断用户这句话要办哪类事，不要回答内容、不要解释。
            只输出一个 JSON 对象，格式：{"scene":"下面六个代号之一","confidence":0.0到1.0}
            六个代号：
            MEETING_MINUTES（会议纪要、录音转写、会议记录、会后行动项）
            DOCUMENT_PROCESSING（文档摘要、比对、起草初稿、上传解析、导出）
            SCHEDULE_MANAGEMENT（日程、会议室预约、改期、取消会议、冲突检查）
            KNOWLEDGE_QA（查制度、政策、标准、流程、知识库问答）
            TASK_COLLABORATION（待办拆解、分派指派、负责人、进度跟进、看板）
            GENERAL（打招呼、闲聊、与办公业务无关的话）
            判断规则：一句话跨了多个场景或拿不准，confidence 给 0.4 以下；有明确单一场景给 0.8 以上。
            只输出 JSON，不要 Markdown 代码块以外的任何文字。
            """;

    private final QwenService qwenService;
    private final ObjectMapper objectMapper;
    private final SupervisorProperties props;

    public QwenIntentClassifier(QwenService qwenService, ObjectMapper objectMapper, SupervisorProperties props) {
        this.qwenService = qwenService;
        this.objectMapper = objectMapper;
        this.props = props;
    }

    @Override
    public RouteDecision classify(String content, boolean hasAttachments) {
        if (!props.isModelEnabled()) {
            return null;
        }
        String text = content == null ? "" : content;
        if (text.length() > props.getMaxPromptChars()) {
            text = text.substring(0, props.getMaxPromptChars());
        }
        Map<String, Object> system = new LinkedHashMap<>();
        system.put("role", "system");
        system.put("content", SYSTEM_PROMPT);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("role", "user");
        user.put("content", "附件情况：" + (hasAttachments ? "有附件" : "无附件") + "\n用户消息：" + text);
        try {
            QwenChatResult result = qwenService.chat(List.of(system, user));
            JsonNode node = parseJsonObject(result == null ? "" : result.reply());
            if (node == null || !node.isObject()) {
                log.warn("supervisor intent invalid json");
                return null;
            }
            String scene = node.path("scene").asText("").trim().toUpperCase(Locale.ROOT);
            if (!SupervisorScenes.isValid(scene)) {
                log.warn("supervisor intent invalid scene");
                return null;
            }
            double confidence = node.path("confidence").asDouble(-1);
            if (confidence < 0 || confidence > 1) {
                log.warn("supervisor intent invalid confidence");
                return null;
            }
            return RouteDecision.routed(scene, confidence, RouteDecision.SOURCE_QWEN);
        } catch (ContentSafetyBlockedException e) {
            // B5 内容安全拦截必须原样透出（A0402 + 合规提示），不得降级成规则兜底/澄清
            throw e;
        } catch (RuntimeException e) {
            log.warn("supervisor intent degraded reason={}", e.getClass().getSimpleName());
            return null;
        }
    }

    /** 兼容模型带 ```json 围栏或前后缀解释文字的情况，只取第一个 JSON 对象 */
    private JsonNode parseJsonObject(String reply) {
        if (!StringUtils.hasText(reply)) {
            return null;
        }
        String text = reply.trim();
        if (text.startsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            int fenceEnd = text.lastIndexOf("```");
            if (firstLineEnd >= 0 && fenceEnd > firstLineEnd) {
                text = text.substring(firstLineEnd + 1, fenceEnd).trim();
            }
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return objectMapper.readTree(text.substring(start, end + 1));
        } catch (Exception e) {
            return null;
        }
    }
}
