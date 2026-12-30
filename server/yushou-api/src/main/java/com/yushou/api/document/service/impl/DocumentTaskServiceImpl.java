package com.yushou.api.document.service.impl;

import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.document.support.DocumentLlmGenerator;
import com.yushou.api.document.support.SensitivityMasker;
import com.yushou.api.document.support.DocAuditSupport;
import com.yushou.api.document.service.DocumentTaskService;
import com.yushou.api.document.render.DraftFileRenderer;

import com.yushou.common.api.TraceContext;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.api.config.AsyncConfig;
import com.yushou.api.document.dto.ComparisonRequest;
import com.yushou.api.document.dto.DraftRequest;
import com.yushou.api.document.dto.SummaryRequest;
import com.yushou.api.document.dto.TaskAcceptedResponse;
import com.yushou.mapper.ExportTaskMapper;
import com.yushou.api.document.model.ParseModels.ParseBlock;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.FileStorageService;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.DocumentSummary;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.DocumentSummaryMapper;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.support.KbIds;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 第八章文档 AI 任务：8.6 生成摘要、8.7 多文档比对、8.8 生成文档初稿。
 * 接口只创建 task（HTTP 202 {taskId, status=CREATED}），实际生成在后台线程池执行并把结果写入
 * task.output_refs（摘要/比对/草稿文档/导出单），任务事件写入 task_event，供任务中心与 SSE 使用。
 * 生成优先调用大模型（{@link DocumentLlmGenerator}，outputRefs 标注 answerMode=QWEN 与 modelName）；
 * 无密钥、模型调用失败或结果不可用时回落本地抽取式实现（answerMode=LOCAL，modelName=local-extractive-1.0），
 * 输入不足时明确提示而不会编造内容。
 */
@Service
public class DocumentTaskServiceImpl implements DocumentTaskService {

    private static final Logger log = LoggerFactory.getLogger(DocumentTaskServiceImpl.class);

    private static final int MAX_REFERENCE_DOCS = 5;
    private static final int MAX_DIMENSIONS = 20;
    private static final int SUMMARY_MAX_CHARS = 900;
    /** LLM 摘要送入模型的资料规模（比本地抽取更宽，便于模型归纳） */
    private static final int LLM_SUMMARY_MAX_BLOCKS = 8;
    private static final int LLM_SUMMARY_MAX_CHARS = 5000;
    private static final int LLM_OUTLINE_MAX_CHARS = 800;
    private static final long PARSE_WAIT_TIMEOUT_MS = 20_000L;
    /** 摘要生成位超过该时长未完成视为失效，允许重新发起 */
    private static final long SUMMARY_GENERATING_STALE_MINUTES = 10;
    private static final DateTimeFormatter YEAR_MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");
    private static final Pattern ASCII_WORD = Pattern.compile("[a-z0-9]{2,}");

    private final DocAccessService docAccess;
    private final KbAccessService kbAccess;
    private final DocumentMapper documentMapper;
    private final DocumentSummaryMapper documentSummaryMapper;
    private final FileObjectMapper fileObjectMapper;
    private final FileStorageService fileStorage;
    private final StorageProperties storageProperties;
    private final TaskExecutionService taskExecution;
    private final ExportTaskMapper exportMapper;
    private final DocAuditSupport audit;
    private final DraftFileRenderer renderer;
    private final DocumentLlmGenerator llmGenerator;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor taskExecutor;

    public DocumentTaskServiceImpl(DocAccessService docAccess,
                               KbAccessService kbAccess,
                               DocumentMapper documentMapper,
                               DocumentSummaryMapper documentSummaryMapper,
                               FileObjectMapper fileObjectMapper,
                               FileStorageService fileStorage,
                               StorageProperties storageProperties,
                               TaskExecutionService taskExecution,
                               ExportTaskMapper exportMapper,
                               DocAuditSupport audit,
                               DraftFileRenderer renderer,
                               DocumentLlmGenerator llmGenerator,
                               ObjectMapper objectMapper,
                               @Qualifier(AsyncConfig.TASK_EXECUTOR) ThreadPoolTaskExecutor taskExecutor) {
        this.docAccess = docAccess;
        this.kbAccess = kbAccess;
        this.documentMapper = documentMapper;
        this.documentSummaryMapper = documentSummaryMapper;
        this.fileObjectMapper = fileObjectMapper;
        this.fileStorage = fileStorage;
        this.storageProperties = storageProperties;
        this.taskExecution = taskExecution;
        this.exportMapper = exportMapper;
        this.audit = audit;
        this.renderer = renderer;
        this.llmGenerator = llmGenerator;
        this.objectMapper = objectMapper;
        this.taskExecutor = taskExecutor;
    }

    // ================================================================== 8.6 生成文档摘要

    @Override
    public TaskAcceptedResponse summarize(String documentIdRaw, SummaryRequest request) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:process");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long documentId = docAccess.parseId(documentIdRaw, "documentId");
        Document doc = documentMapper.selectActive(documentId, tenantId);
        if (doc == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "document not found: " + documentId);
        }
        docAccess.requireReadable(doc, user);
        boolean maskSensitive = docAccess.requiresSensitivityMask(doc, user);

        String focus = request == null || request.focus() == null ? "" : request.focus().trim();
        if (focus.length() > 500) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "focus must be at most 500 characters");
        }
        String templateId = request == null || request.templateId() == null ? "" : request.templateId().trim();
        if (templateId.length() > 64) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "templateId must be at most 64 characters");
        }

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("documentId", String.valueOf(documentId));
        input.put("focus", focus);
        input.put("templateId", templateId);
        // 同一文档已有进行中的摘要任务时复用原任务，避免并发重复生成、互相覆盖
        long taskId = SnowflakeIdGenerator.nextId();
        OffsetDateTime staleBefore = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(SUMMARY_GENERATING_STALE_MINUTES);
        Long claimed = documentSummaryMapper.claimGenerating(SnowflakeIdGenerator.nextId(), tenantId, documentId,
                taskId, userId, staleBefore);
        if (claimed == null) {
            DocumentSummary running = documentSummaryMapper.selectByDocument(tenantId, documentId);
            if (running != null && running.getGeneratingTaskId() != null) {
                return new TaskAcceptedResponse(String.valueOf(running.getGeneratingTaskId()), "RUNNING");
            }
            claimed = documentSummaryMapper.claimGenerating(SnowflakeIdGenerator.nextId(), tenantId, documentId,
                    taskId, userId, staleBefore);
            if (claimed == null) {
                throw new BizException(ErrorCode.STATE_CONFLICT, "document summary task is already running");
            }
        }
        try {
            taskExecution.createTask(taskId, tenantId, userId, "DOCUMENT_PROCESSING",
                    truncate("生成文档摘要：" + nullToEmpty(doc.getName()), 128), null, null,
                    input, List.of("SUPERVISOR", "DOCUMENT_SUMMARY_AGENT"));
        } catch (RuntimeException e) {
            documentSummaryMapper.clearGenerating(tenantId, documentId, taskId);
            throw e;
        }
        long stepId = taskExecution.addStep(tenantId, taskId, 1, "GENERATE_SUMMARY",
                "生成文档摘要", "DOCUMENT_SUMMARY_AGENT", truncate("文档：" + doc.getName() + "；关注点：" + focus, 500));
        audit.record(user, tenantId, userId, "DOCUMENT_SUMMARY_TASK", "DOCUMENT",
                String.valueOf(documentId), "task:" + taskId + ":" + focus);

        String traceId = TraceContext.currentOrNew();
        submit(traceId, () -> runSummary(taskId, stepId, tenantId, userId, documentId, focus, templateId,
                maskSensitive));
        return new TaskAcceptedResponse(String.valueOf(taskId), "CREATED");
    }

    private void runSummary(long taskId, long stepId, long tenantId, long userId,
                            long documentId, String focus, String templateId, boolean maskSensitive) {
        try {
            taskExecution.markPlanning(taskId, tenantId, 10);
            taskExecution.markRunning(taskId, tenantId, 20, "GENERATE_SUMMARY");
            taskExecution.startStep(tenantId, taskId, stepId, "GENERATE_SUMMARY", "DOCUMENT_SUMMARY_AGENT");

            Document doc = waitForParsed(documentId, tenantId, PARSE_WAIT_TIMEOUT_MS);
            if (doc == null) {
                throw new AiTaskException("A0420", "document not found", "文档不存在或已被删除。", false);
            }
            if ("FAILED".equals(doc.getParseStatus())) {
                throw new AiTaskException("B0321", "document parse failed",
                        "文档解析失败，无法生成摘要，请重新上传文档。", true);
            }
            // 摘要按原文生成并落库，读取时由 latestSummary 按查看者密级脱敏，避免脱敏版覆盖唯一一份摘要
            List<ParseBlock> blocks = readBlocks(doc.getParseBlocks());
            SummaryResult result = buildSummary(doc, blocks, focus);
            persistSummary(tenantId, documentId, userId, taskId, focus, templateId, result);

            Map<String, Object> refs = new LinkedHashMap<>();
            refs.put("documentId", String.valueOf(documentId));
            // 任务中心 outputRefs 仍需按任务发起者权限脱敏（非所有者查看 L3 文档时）
            refs.put("summary", maskSensitive ? SensitivityMasker.mask(result.summary) : result.summary);
            refs.put("citations", maskSensitive
                    ? SensitivityMasker.maskCitations(result.citations()) : result.citations());
            refs.put("answerMode", result.answerMode());
            refs.put("modelName", result.modelName());
            if (StringUtils.hasText(templateId)) {
                refs.put("templateId", templateId);
            }
            String outSummary = "已生成《" + nullToEmpty(doc.getName()) + "》摘要（"
                    + result.summary.length() + " 字，引用 " + result.citations.size() + " 处原文）";
            taskExecution.completeStep(tenantId, taskId, stepId, "GENERATE_SUMMARY",
                    "DOCUMENT_SUMMARY_AGENT", truncate(outSummary, 500));
            taskExecution.completeTask(taskId, tenantId, outSummary, refs);
        } catch (AiTaskException e) {
            failTask(taskId, stepId, tenantId, "GENERATE_SUMMARY", "DOCUMENT_SUMMARY_AGENT", e);
        } catch (Exception e) {
            log.error("summary task failed, taskId={}, documentId={}", taskId, documentId, e);
            failTask(taskId, stepId, tenantId, "GENERATE_SUMMARY", "DOCUMENT_SUMMARY_AGENT",
                    new AiTaskException("B0001", "summary generation failed", "生成摘要失败，请稍后重试。", true));
        } finally {
            clearGeneratingQuietly(tenantId, documentId, taskId);
        }
    }

    /** 生成结束（成功/失败/异常）后释放摘要生成位，避免后续请求一直被判定为进行中 */
    private void clearGeneratingQuietly(long tenantId, long documentId, long taskId) {
        try {
            documentSummaryMapper.clearGenerating(tenantId, documentId, taskId);
        } catch (Exception e) {
            log.warn("clear summary generating flag failed, documentId={}, taskId={}", documentId, taskId, e);
        }
    }

    /** 摘要持久化到 document_summary（每个文档保留最新一份），供详情弹窗与列表标记读取 */
    private void persistSummary(long tenantId, long documentId, long userId, long taskId,
                                String focus, String templateId, SummaryResult result) {
        String citationsJson;
        try {
            citationsJson = objectMapper.writeValueAsString(result.citations() == null ? List.of() : result.citations());
        } catch (Exception e) {
            throw new RuntimeException("serialize summary citations failed", e);
        }
        DocumentSummary entity = new DocumentSummary();
        entity.setId(SnowflakeIdGenerator.nextId());
        entity.setTenantId(tenantId);
        entity.setDocumentId(documentId);
        entity.setSummary(result.summary() == null ? "" : result.summary());
        entity.setCitations(citationsJson);
        entity.setFocus(truncate(focus == null ? "" : focus, 500));
        entity.setTemplateId(truncate(templateId == null ? "" : templateId, 64));
        entity.setTaskId(taskId);
        entity.setCreatedBy(userId);
        documentSummaryMapper.upsert(entity);
    }

    private SummaryResult buildSummary(Document doc, List<ParseBlock> blocks, String focus) {
        List<BlockRef> textBlocks = textBlocks(blocks);
        if (textBlocks.isEmpty()) {
            String summary = "《" + nullToEmpty(doc.getName())
                    + "》未提取到可读文本（可能为扫描件或纯图片），无法生成内容摘要，请人工核对原文。";
            return new SummaryResult(summary, List.of(), "LOCAL", DocumentLlmGenerator.LOCAL_MODEL);
        }
        int pageCount = doc.getPageCount() == null ? 0 : doc.getPageCount();
        // B2：优先由大模型生成摘要（按关注点挑选较多资料块送入模型）；无密钥/失败回落本地抽取式
        if (llmGenerator != null && llmGenerator.available()) {
            List<BlockRef> llmSelected = selectSummaryBlocks(textBlocks, focus,
                    LLM_SUMMARY_MAX_BLOCKS, LLM_SUMMARY_MAX_CHARS);
            if (!llmSelected.isEmpty()) {
                List<DocumentLlmGenerator.Source> sources = new ArrayList<>();
                int sourceIndex = 0;
                for (BlockRef ref : llmSelected) {
                    sourceIndex++;
                    sources.add(new DocumentLlmGenerator.Source(sourceIndex, nullToEmpty(doc.getName()),
                            ref.block().pageNo(), nullToEmpty(ref.block().sectionPath()), ref.text()));
                }
                DocumentLlmGenerator.LlmText generated = llmGenerator.summarize(nullToEmpty(doc.getName()),
                        pageCount, Boolean.TRUE.equals(doc.getOcrUsed()), focus, sources);
                if (generated != null && StringUtils.hasText(generated.text())) {
                    return new SummaryResult(generated.text(), summaryCitations(doc, llmSelected), "QWEN",
                            generated.modelName());
                }
            }
        }
        Set<String> focusTokens = tokens(focus);
        List<BlockRef> selected = new ArrayList<>();
        String note = "";
        if (focusTokens.isEmpty()) {
            int total = 0;
            for (BlockRef ref : textBlocks) {
                if (selected.size() >= 4 || total >= SUMMARY_MAX_CHARS) {
                    break;
                }
                if (ref.text().length() < 8 && !"HEADING".equals(ref.block().blockType())) {
                    continue;
                }
                selected.add(ref);
                total += ref.text().length();
            }
        } else {
            List<ScoredBlock> scored = new ArrayList<>();
            for (BlockRef ref : textBlocks) {
                int score = overlap(focusTokens, tokens(ref.text()));
                if (score > 0) {
                    scored.add(new ScoredBlock(ref, score));
                }
            }
            scored.sort(Comparator.comparingInt(ScoredBlock::score).reversed()
                    .thenComparingInt(s -> s.ref().index()));
            int total = 0;
            for (ScoredBlock sb : scored) {
                if (selected.size() >= 4 || total >= SUMMARY_MAX_CHARS) {
                    break;
                }
                selected.add(sb.ref());
                total += sb.ref().text().length();
            }
            if (selected.isEmpty()) {
                note = "未找到与关注点直接匹配的段落，以下为文档整体要点。";
                for (BlockRef ref : textBlocks) {
                    if (selected.size() >= 3 || total >= SUMMARY_MAX_CHARS) {
                        break;
                    }
                    selected.add(ref);
                    total += ref.text().length();
                }
            }
        }
        selected.sort(Comparator.comparingInt(BlockRef::index));

        StringBuilder sb = new StringBuilder();
        sb.append("《").append(nullToEmpty(doc.getName())).append("》文档摘要\n");
        sb.append("一、文档概况\n");
        sb.append("文档共 ").append(pageCount > 0 ? pageCount : 1).append(" 页，包含 ")
                .append(blocks.size()).append(" 个结构块");
        if (Boolean.TRUE.equals(doc.getOcrUsed())) {
            sb.append("，含扫描件/图片页，OCR 识别置信度较低，请人工核对");
        }
        sb.append("。");
        if (StringUtils.hasText(focus)) {
            sb.append("本次摘要重点关注：").append(focus).append("。");
        }
        if (StringUtils.hasText(note)) {
            sb.append(note);
        }
        sb.append("\n二、主要内容\n");
        List<Map<String, Object>> citations = new ArrayList<>();
        int citationIndex = 0;
        for (BlockRef ref : selected) {
            citationIndex++;
            String snippet = truncate(normalizeSpace(ref.text()), 220);
            sb.append(citationIndex).append(". ").append(snippet).append(" [").append(citationIndex).append("]\n");
            citations.add(summaryCitation(doc, citationIndex, ref));
        }
        sb.append("三、说明\n以上内容均摘自文档原文，引用位置见标注；完整条款请核对原文对应页码。");
        return new SummaryResult(sb.toString(), citations, "LOCAL", DocumentLlmGenerator.LOCAL_MODEL);
    }

    /** 按关注点挑选送入模型的资料块（与本地摘要同类打分，块数与字数上限更宽），按原文顺序返回。 */
    private List<BlockRef> selectSummaryBlocks(List<BlockRef> textBlocks, String focus,
                                               int maxBlocks, int maxChars) {
        Set<String> focusTokens = tokens(focus);
        List<BlockRef> selected = new ArrayList<>();
        if (focusTokens.isEmpty()) {
            int total = 0;
            for (BlockRef ref : textBlocks) {
                if (selected.size() >= maxBlocks || total >= maxChars) {
                    break;
                }
                if (ref.text().length() < 8 && !"HEADING".equals(ref.block().blockType())) {
                    continue;
                }
                selected.add(ref);
                total += ref.text().length();
            }
            return selected;
        }
        List<ScoredBlock> scored = new ArrayList<>();
        for (BlockRef ref : textBlocks) {
            int score = overlap(focusTokens, tokens(ref.text()));
            if (score > 0) {
                scored.add(new ScoredBlock(ref, score));
            }
        }
        scored.sort(Comparator.comparingInt(ScoredBlock::score).reversed()
                .thenComparingInt(s -> s.ref().index()));
        int total = 0;
        for (ScoredBlock sb : scored) {
            if (selected.size() >= maxBlocks || total >= maxChars) {
                break;
            }
            selected.add(sb.ref());
            total += sb.ref().text().length();
        }
        if (selected.isEmpty()) {
            for (BlockRef ref : textBlocks) {
                if (selected.size() >= Math.min(maxBlocks, 6) || total >= maxChars) {
                    break;
                }
                if (ref.text().length() < 8 && !"HEADING".equals(ref.block().blockType())) {
                    continue;
                }
                selected.add(ref);
                total += ref.text().length();
            }
        }
        selected.sort(Comparator.comparingInt(BlockRef::index));
        return selected;
    }

    /** 摘要引用列表（与本地抽取式共用同一结构，序号与送入模型的资料序号一一对应）。 */
    private List<Map<String, Object>> summaryCitations(Document doc, List<BlockRef> selected) {
        List<Map<String, Object>> citations = new ArrayList<>();
        int index = 0;
        for (BlockRef ref : selected) {
            index++;
            citations.add(summaryCitation(doc, index, ref));
        }
        return citations;
    }

    private static Map<String, Object> summaryCitation(Document doc, int index, BlockRef ref) {
        String snippet = truncate(normalizeSpace(ref.text()), 220);
        Map<String, Object> citation = new LinkedHashMap<>();
        citation.put("index", index);
        citation.put("documentId", String.valueOf(doc.getId()));
        citation.put("documentName", nullToEmpty(doc.getName()));
        citation.put("pageNo", ref.block().pageNo());
        citation.put("sectionPath", nullToEmpty(ref.block().sectionPath()));
        citation.put("quote", truncate(snippet, 180));
        return citation;
    }

    // ================================================================== 8.7 多文档比对

    @Override
    public TaskAcceptedResponse compare(ComparisonRequest request) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:process");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        if (request == null || request.documentIds() == null || request.documentIds().isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "documentIds is required");
        }
        if (request.documentIds().size() < 2 || request.documentIds().size() > MAX_REFERENCE_DOCS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "documentIds must contain 2 to 5 ids");
        }
        LinkedHashSet<Long> idSet = new LinkedHashSet<>();
        for (String raw : request.documentIds()) {
            idSet.add(docAccess.parseId(raw, "documentIds"));
        }
        if (idSet.size() < 2) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "documentIds must contain 2 to 5 distinct ids");
        }
        List<Long> documentIds = new ArrayList<>(idSet);
        List<Document> docs = new ArrayList<>();
        Map<Long, Boolean> maskByDocId = new LinkedHashMap<>();
        for (Long id : documentIds) {
            Document doc = documentMapper.selectActive(id, tenantId);
            if (doc == null) {
                throw new BizException(ErrorCode.NOT_FOUND, "document not found: " + id);
            }
            docAccess.requireReadable(doc, user);
            docs.add(doc);
            maskByDocId.put(id, docAccess.requiresSensitivityMask(doc, user));
        }
        List<String> dimensions = normalizeDimensions(request.dimensions());
        String instruction = request.instruction() == null ? "" : request.instruction().trim();
        if (instruction.length() > 500) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "instruction must be at most 500 characters");
        }

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("documentIds", documentIds.stream().map(String::valueOf).toList());
        input.put("dimensions", dimensions);
        input.put("instruction", instruction);
        long taskId = taskExecution.createTask(tenantId, userId, "DOCUMENT_PROCESSING",
                truncate("多文档比对：" + docs.size() + " 篇文档", 128), null, null,
                input, List.of("SUPERVISOR", "DOCUMENT_COMPARE_AGENT"));
        long stepId = taskExecution.addStep(tenantId, taskId, 1, "COMPARE_DOCUMENTS",
                "多文档差异比对", "DOCUMENT_COMPARE_AGENT",
                truncate("比对 " + docs.size() + " 篇文档", 500));
        audit.record(user, tenantId, userId, "DOCUMENT_COMPARISON_TASK", "DOCUMENT",
                String.join(",", documentIds.stream().map(String::valueOf).toList()),
                "task:" + taskId + ":" + String.join("|", dimensions));

        String traceId = TraceContext.currentOrNew();
        submit(traceId, () -> runComparison(taskId, stepId, tenantId, userId, documentIds, dimensions, instruction,
                maskByDocId));
        return new TaskAcceptedResponse(String.valueOf(taskId), "CREATED");
    }

    private void runComparison(long taskId, long stepId, long tenantId, long userId,
                               List<Long> documentIds, List<String> dimensions, String instruction,
                               Map<Long, Boolean> maskByDocId) {
        try {
            taskExecution.markPlanning(taskId, tenantId, 10);
            taskExecution.markRunning(taskId, tenantId, 20, "COMPARE_DOCUMENTS");
            taskExecution.startStep(tenantId, taskId, stepId, "COMPARE_DOCUMENTS", "DOCUMENT_COMPARE_AGENT");

            List<Document> docs = new ArrayList<>();
            for (Long id : documentIds) {
                Document doc = waitForParsed(id, tenantId, PARSE_WAIT_TIMEOUT_MS);
                if (doc == null) {
                    throw new AiTaskException("A0420", "document not found: " + id,
                            "参与比对的文档不存在或已被删除。", false);
                }
                if ("FAILED".equals(doc.getParseStatus())) {
                    throw new AiTaskException("B0321", "document parse failed: " + id,
                            "参与比对的文档尚未解析成功，请稍后重试。", true);
                }
                docs.add(doc);
            }
            String answerMode = "LOCAL";
            String modelName = DocumentLlmGenerator.LOCAL_MODEL;
            List<String> dims;
            if (!dimensions.isEmpty()) {
                dims = dimensions;
            } else {
                // B2：未指定维度时优先由模型提炼要点维度，不可用/失败回落标题维度
                DocumentLlmGenerator.LlmDimensions suggested = llmGenerator == null ? null
                        : llmGenerator.suggestDimensions(buildDocOutlines(docs, maskByDocId));
                if (suggested != null && !suggested.dimensions().isEmpty()) {
                    dims = suggested.dimensions();
                    answerMode = "QWEN";
                    modelName = suggested.modelName();
                } else {
                    dims = autoDimensions(docs, maskByDocId);
                }
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (String dim : dims) {
                Set<String> dimTokens = tokens(dim);
                List<Map<String, Object>> findings = new ArrayList<>();
                List<DocumentLlmGenerator.Finding> findingInputs = new ArrayList<>();
                int matched = 0;
                for (Document doc : docs) {
                    boolean mask = Boolean.TRUE.equals(maskByDocId.get(doc.getId()));
                    BlockMatch match = bestMatch(SensitivityMasker.maskBlocks(
                            readBlocks(doc.getParseBlocks()), mask), dim, dimTokens);
                    Map<String, Object> finding = new LinkedHashMap<>();
                    finding.put("documentId", String.valueOf(doc.getId()));
                    finding.put("documentName", nullToEmpty(doc.getName()));
                    finding.put("pageNo", match.pageNo());
                    finding.put("sectionPath", match.sectionPath());
                    finding.put("quote", match.quote());
                    finding.put("matched", match.matched());
                    if (match.matched()) {
                        matched++;
                    }
                    findings.add(finding);
                    findingInputs.add(new DocumentLlmGenerator.Finding(nullToEmpty(doc.getName()),
                            match.quote(), match.matched()));
                }
                String difference = null;
                if (llmGenerator != null && llmGenerator.available()) {
                    DocumentLlmGenerator.LlmText generated = llmGenerator.differenceSummary(dim, findingInputs);
                    if (generated != null && StringUtils.hasText(generated.text())) {
                        difference = generated.text();
                        answerMode = "QWEN";
                        modelName = generated.modelName();
                    }
                }
                if (difference == null) {
                    difference = differenceSummary(matched, docs.size());
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("dimension", dim);
                item.put("findings", findings);
                item.put("differenceSummary", difference);
                items.add(item);
            }

            Map<String, Object> comparison = new LinkedHashMap<>();
            comparison.put("dimensions", dims);
            comparison.put("items", items);
            comparison.put("generatedAt", nowGmt());
            Map<String, Object> refs = new LinkedHashMap<>();
            refs.put("documentIds", documentIds.stream().map(String::valueOf).toList());
            refs.put("comparison", comparison);
            refs.put("answerMode", answerMode);
            refs.put("modelName", modelName);
            if (StringUtils.hasText(instruction)) {
                refs.put("instruction", instruction);
            }
            String outSummary = "已完成 " + docs.size() + " 份文档在 " + dims.size() + " 个维度上的比对，共 "
                    + items.size() + " 个差异项";
            taskExecution.completeStep(tenantId, taskId, stepId, "COMPARE_DOCUMENTS",
                    "DOCUMENT_COMPARE_AGENT", truncate(outSummary, 500));
            taskExecution.completeTask(taskId, tenantId, outSummary, refs);
        } catch (AiTaskException e) {
            failTask(taskId, stepId, tenantId, "COMPARE_DOCUMENTS", "DOCUMENT_COMPARE_AGENT", e);
        } catch (Exception e) {
            log.error("comparison task failed, taskId={}", taskId, e);
            failTask(taskId, stepId, tenantId, "COMPARE_DOCUMENTS", "DOCUMENT_COMPARE_AGENT",
                    new AiTaskException("B0001", "comparison failed", "多文档比对失败，请稍后重试。", true));
        }
    }

    private List<String> normalizeDimensions(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        if (raw.size() > MAX_DIMENSIONS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "dimensions must contain at most 20 items");
        }
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String item : raw) {
            if (!StringUtils.hasText(item)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "dimensions must not contain blank items");
            }
            String value = item.trim();
            if (value.length() > 50) {
                throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "each dimension must be at most 50 characters");
            }
            set.add(value);
        }
        return new ArrayList<>(set);
    }

    private List<String> autoDimensions(List<Document> docs, Map<Long, Boolean> maskByDocId) {
        LinkedHashSet<String> headings = new LinkedHashSet<>();
        for (Document doc : docs) {
            boolean mask = Boolean.TRUE.equals(maskByDocId.get(doc.getId()));
            for (ParseBlock block : SensitivityMasker.maskBlocks(readBlocks(doc.getParseBlocks()), mask)) {
                String type = block.blockType();
                if (block.text() != null && StringUtils.hasText(block.text())
                        && ("TITLE".equals(type) || "HEADING".equals(type))) {
                    String text = block.text().trim();
                    if (text.length() <= 50) {
                        headings.add(text);
                    }
                }
                if (headings.size() >= 5) {
                    break;
                }
            }
            if (headings.size() >= 5) {
                break;
            }
        }
        if (headings.isEmpty()) {
            // 没有标题结构时，取所有文档共有/出现的关键词作为维度兜底
            return List.of("主要内容");
        }
        return new ArrayList<>(headings);
    }

    /** 模型提炼比对维度的输入：每份文档取标题与少量正文片段（按查看者权限脱敏后）。 */
    private List<DocumentLlmGenerator.DocOutline> buildDocOutlines(List<Document> docs,
                                                                   Map<Long, Boolean> maskByDocId) {
        List<DocumentLlmGenerator.DocOutline> outlines = new ArrayList<>();
        for (Document doc : docs) {
            boolean mask = Boolean.TRUE.equals(maskByDocId.get(doc.getId()));
            List<ParseBlock> masked = SensitivityMasker.maskBlocks(readBlocks(doc.getParseBlocks()), mask);
            StringBuilder outline = new StringBuilder();
            int headings = 0;
            int excerpts = 0;
            for (ParseBlock block : masked) {
                if (block == null || !StringUtils.hasText(block.text())) {
                    continue;
                }
                String type = block.blockType() == null ? "" : block.blockType();
                String text = normalizeSpace(block.text());
                if ("TITLE".equals(type) || "HEADING".equals(type)) {
                    if (headings < 8) {
                        outline.append("- ").append(truncate(text, 60)).append("\n");
                        headings++;
                    }
                } else if (excerpts < 3 && text.length() >= 8) {
                    outline.append("- ").append(truncate(text, 160)).append("\n");
                    excerpts++;
                }
                if (headings >= 8 && excerpts >= 3) {
                    break;
                }
            }
            outlines.add(new DocumentLlmGenerator.DocOutline(nullToEmpty(doc.getName()),
                    truncate(outline.toString(), LLM_OUTLINE_MAX_CHARS)));
        }
        return outlines;
    }

    private BlockMatch bestMatch(List<ParseBlock> blocks, String dimension, Set<String> dimTokens) {
        List<BlockRef> candidates = textBlocks(blocks);
        if (candidates.isEmpty()) {
            return new BlockMatch(0, "", "", false);
        }
        BlockMatch best = null;
        int bestScore = 0;
        for (BlockRef ref : candidates) {
            ParseBlock block = ref.block();
            String type = block.blockType() == null ? "" : block.blockType();
            int score = 0;
            if (ref.text().contains(dimension)
                    || (block.sectionPath() != null && block.sectionPath().contains(dimension))) {
                score += 10;
            }
            score += overlap(dimTokens, tokens(ref.text())) * 2;
            if ("HEADING".equals(type) || "TITLE".equals(type)) {
                score -= 1;
            }
            if (score > bestScore) {
                bestScore = score;
                best = new BlockMatch(block.pageNo(), nullToEmpty(block.sectionPath()),
                        truncate(normalizeSpace(ref.text()), 180), true);
            }
        }
        if (best != null) {
            return best;
        }
        // “主要内容”兜底维度：取第一段正文
        if ("主要内容".equals(dimension)) {
            for (BlockRef ref : candidates) {
                String type = ref.block().blockType();
                if (!"HEADING".equals(type) && !"TITLE".equals(type)) {
                    return new BlockMatch(ref.block().pageNo(), nullToEmpty(ref.block().sectionPath()),
                            truncate(normalizeSpace(ref.text()), 180), true);
                }
            }
            BlockRef first = candidates.get(0);
            return new BlockMatch(first.block().pageNo(), nullToEmpty(first.block().sectionPath()),
                    truncate(normalizeSpace(first.text()), 180), true);
        }
        return new BlockMatch(0, "", "", false);
    }

    private static String differenceSummary(int matched, int total) {
        if (matched == 0) {
            return "参与比对的文档中均未找到与该维度直接相关的内容，建议人工核对原文。";
        }
        if (matched == total) {
            return "各文档均包含该维度相关内容，具体表述与数值请对照引用原文。";
        }
        if (matched == 1) {
            return "仅 1 份文档包含与该维度相关的内容，其余 " + (total - 1) + " 份文档未明确提及。";
        }
        return matched + " 份文档包含相关内容，另有 " + (total - matched) + " 份文档未明确提及。";
    }

    // ================================================================== 8.8 生成文档初稿

    @Override
    public TaskAcceptedResponse draft(DraftRequest request) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:process");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        if (request == null || !StringUtils.hasText(request.instruction())) {
            throw new BizException(ErrorCode.PARAM_MISSING, "instruction is required");
        }
        String instruction = request.instruction().trim();
        if (instruction.length() > 2000) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "instruction must be at most 2000 characters");
        }
        List<Long> referenceIds = new ArrayList<>();
        Map<Long, Boolean> maskByDocId = new LinkedHashMap<>();
        if (request.referenceDocumentIds() != null && !request.referenceDocumentIds().isEmpty()) {
            if (request.referenceDocumentIds().size() > MAX_REFERENCE_DOCS) {
                throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "referenceDocumentIds must contain at most 5 ids");
            }
            LinkedHashSet<Long> set = new LinkedHashSet<>();
            for (String raw : request.referenceDocumentIds()) {
                set.add(docAccess.parseId(raw, "referenceDocumentIds"));
            }
            referenceIds.addAll(set);
            for (Long id : referenceIds) {
                Document doc = documentMapper.selectActive(id, tenantId);
                if (doc == null) {
                    throw new BizException(ErrorCode.NOT_FOUND, "reference document not found: " + id);
                }
                docAccess.requireReadable(doc, user);
                maskByDocId.put(id, docAccess.requiresSensitivityMask(doc, user));
            }
        }
        String templateId = request.templateId() == null ? "" : request.templateId().trim();
        if (templateId.length() > 64) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "templateId must be at most 64 characters");
        }
        String outputFormat = StringUtils.hasText(request.outputFormat())
                ? request.outputFormat().trim().toUpperCase(Locale.ROOT) : "DOCX";
        if (!"DOCX".equals(outputFormat) && !"PDF".equals(outputFormat)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid outputFormat: " + request.outputFormat());
        }
        String lengthHint = StringUtils.hasText(request.lengthHint())
                ? request.lengthHint().trim().toUpperCase(Locale.ROOT) : "MEDIUM";
        if (!"SHORT".equals(lengthHint) && !"MEDIUM".equals(lengthHint) && !"LONG".equals(lengthHint)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid lengthHint: " + request.lengthHint());
        }

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("instruction", instruction);
        input.put("referenceDocumentIds", referenceIds.stream().map(String::valueOf).toList());
        input.put("templateId", templateId);
        input.put("outputFormat", outputFormat);
        input.put("lengthHint", lengthHint);
        long taskId = taskExecution.createTask(tenantId, userId, "DOCUMENT_PROCESSING",
                truncate("生成文档初稿：" + instruction, 128), null, null,
                input, List.of("SUPERVISOR", "DOCUMENT_DRAFT_AGENT"));
        long stepId = taskExecution.addStep(tenantId, taskId, 1, "GENERATE_DRAFT",
                "生成文档初稿", "DOCUMENT_DRAFT_AGENT", truncate("指令：" + instruction, 500));
        audit.record(user, tenantId, userId, "DOCUMENT_DRAFT_TASK", "DOCUMENT",
                referenceIds.isEmpty() ? "-" : String.join(",", referenceIds.stream().map(String::valueOf).toList()),
                "task:" + taskId + ":" + instruction);

        String traceId = TraceContext.currentOrNew();
        submit(traceId, () -> runDraft(taskId, stepId, tenantId, userId, instruction, referenceIds,
                templateId, outputFormat, lengthHint, maskByDocId));
        return new TaskAcceptedResponse(String.valueOf(taskId), "CREATED");
    }

    private void runDraft(long taskId, long stepId, long tenantId, long userId, String instruction,
                          List<Long> referenceIds, String templateId, String outputFormat, String lengthHint,
                          Map<Long, Boolean> maskByDocId) {
        try {
            taskExecution.markPlanning(taskId, tenantId, 10);
            taskExecution.markRunning(taskId, tenantId, 20, "GENERATE_DRAFT");
            taskExecution.startStep(tenantId, taskId, stepId, "GENERATE_DRAFT", "DOCUMENT_DRAFT_AGENT");

            List<Document> refs = new ArrayList<>();
            for (Long id : referenceIds) {
                Document doc = waitForParsed(id, tenantId, PARSE_WAIT_TIMEOUT_MS);
                if (doc == null) {
                    throw new AiTaskException("A0420", "reference document not found: " + id,
                            "参考文档不存在或已被删除。", false);
                }
                if ("FAILED".equals(doc.getParseStatus())) {
                    throw new AiTaskException("B0321", "reference document parse failed: " + id,
                            "参考文档尚未解析成功，请稍后重试。", true);
                }
                refs.add(doc);
            }

            DraftContent content = buildDraftContent(instruction, refs, lengthHint, templateId, maskByDocId);
            DraftFileRenderer.RenderedFile rendered = renderer.render(outputFormat, content.paragraphs());

            long draftDocumentId = SnowflakeIdGenerator.nextId();
            long fileId = SnowflakeIdGenerator.nextId();
            long exportId = SnowflakeIdGenerator.nextId();
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            String fileName = buildDraftFileName(instruction, rendered.ext());
            String ext = rendered.ext();
            String objectKey = tenantId + "/" + now.format(YEAR_MONTH) + "/" + fileId + "/original." + ext;
            byte[] bytes = rendered.bytes();

            try (ByteArrayInputStream in = new ByteArrayInputStream(bytes)) {
                fileStorage.put(objectKey, in, bytes.length, rendered.mimeType());
            }
            FileObject fileObject = new FileObject();
            fileObject.setId(fileId);
            fileObject.setTenantId(tenantId);
            fileObject.setUploaderId(userId);
            fileObject.setBizType("DOCUMENT");
            fileObject.setName(fileName);
            fileObject.setMimeType(rendered.mimeType());
            fileObject.setSizeBytes((long) bytes.length);
            fileObject.setSha256(sha256Hex(bytes));
            fileObject.setBucket(storageProperties.getBucket());
            fileObject.setObjectKey(objectKey);
            fileObject.setStatus("AVAILABLE");
            fileObject.setCreatedAt(now);
            fileObject.setUpdatedAt(now);
            fileObjectMapper.insert(fileObject);

            List<ParseBlock> draftBlocks = new ArrayList<>();
            int b = 0;
            for (String paragraph : content.paragraphs()) {
                if (!StringUtils.hasText(paragraph)) {
                    continue;
                }
                b++;
                draftBlocks.add(new ParseBlock("b" + b, b == 1 ? "TITLE" : "PARAGRAPH", 1, "",
                        paragraph, null, null));
            }
            Document draftDoc = new Document();
            draftDoc.setId(draftDocumentId);
            draftDoc.setTenantId(tenantId);
            draftDoc.setFileId(fileId);
            draftDoc.setName(fileName);
            draftDoc.setFileType(rendered.format());
            draftDoc.setSizeBytes((long) bytes.length);
            draftDoc.setSensitivityLevel("L2");
            draftDoc.setParseStatus("PARSED");
            draftDoc.setParseError("{}");
            draftDoc.setParseTaskId(null);
            draftDoc.setParserVersion("local-draft-writer-1.0");
            draftDoc.setOcrUsed(false);
            draftDoc.setPageCount(1);
            draftDoc.setParseBlocks(objectMapper.writeValueAsString(draftBlocks));
            draftDoc.setParseWarnings("[]");
            draftDoc.setParseElapsedMs(0L);
            draftDoc.setParsedAt(now);
            draftDoc.setIndexStatus("NOT_INDEXED");
            draftDoc.setChunkCount(0);
            draftDoc.setEffectiveDate(null);
            draftDoc.setOwnerId(userId);
            draftDoc.setOwnerName(kbAccess.resolveUserName(tenantId, userId));
            draftDoc.setVersion(0);
            documentMapper.insertDocument(draftDoc);

            exportMapper.insertDraftExport(exportId, tenantId, userId, draftDocumentId,
                    rendered.format(), fileId, fileName, bytes.length, now);

            Map<String, Object> outRefs = new LinkedHashMap<>();
            outRefs.put("documentId", String.valueOf(draftDocumentId));
            outRefs.put("exportId", String.valueOf(exportId));
            outRefs.put("documentName", fileName);
            outRefs.put("format", rendered.format());
            outRefs.put("requestedFormat", outputFormat);
            outRefs.put("formatFallback", rendered.fallback()
                    || ("PDF".equals(outputFormat) && !"PDF".equals(rendered.format())));
            outRefs.put("citations", content.citations());
            outRefs.put("answerMode", content.answerMode());
            outRefs.put("modelName", content.modelName());
            if (StringUtils.hasText(templateId)) {
                outRefs.put("templateId", templateId);
            }
            String outSummary = "已生成文档初稿《" + fileName + "》，引用 " + content.citations().size() + " 处来源";
            taskExecution.completeStep(tenantId, taskId, stepId, "GENERATE_DRAFT",
                    "DOCUMENT_DRAFT_AGENT", truncate(outSummary, 500));
            taskExecution.completeTask(taskId, tenantId, outSummary, outRefs);
        } catch (AiTaskException e) {
            failTask(taskId, stepId, tenantId, "GENERATE_DRAFT", "DOCUMENT_DRAFT_AGENT", e);
        } catch (BizException e) {
            failTask(taskId, stepId, tenantId, "GENERATE_DRAFT", "DOCUMENT_DRAFT_AGENT",
                    new AiTaskException(e.getErrorCode(), e.getMessage(), e.getUserTip(), true));
        } catch (Exception e) {
            log.error("draft task failed, taskId={}", taskId, e);
            failTask(taskId, stepId, tenantId, "GENERATE_DRAFT", "DOCUMENT_DRAFT_AGENT",
                    new AiTaskException("B0001", "draft generation failed", "生成文档初稿失败，请稍后重试。", true));
        }
    }

    private DraftContent buildDraftContent(String instruction, List<Document> refs, String lengthHint,
                                           String templateId, Map<Long, Boolean> maskByDocId) {
        Set<String> instructionTokens = tokens(instruction);
        List<Map<String, Object>> citations = new ArrayList<>();
        List<DocumentLlmGenerator.Source> sources = new ArrayList<>();
        List<String> excerpts = new ArrayList<>();
        int citationIndex = 0;
        for (Document doc : refs) {
            boolean mask = Boolean.TRUE.equals(maskByDocId.get(doc.getId()));
            List<BlockRef> blocks = textBlocks(SensitivityMasker.maskBlocks(
                    readBlocks(doc.getParseBlocks()), mask));
            if (blocks.isEmpty()) {
                continue;
            }
            List<ScoredBlock> scored = new ArrayList<>();
            for (BlockRef ref : blocks) {
                String type = ref.block().blockType();
                int base = ("TITLE".equals(type) || "HEADING".equals(type)) ? -1 : 0;
                scored.add(new ScoredBlock(ref, overlap(instructionTokens, tokens(ref.text())) + base));
            }
            scored.sort(Comparator.comparingInt(ScoredBlock::score).reversed()
                    .thenComparingInt(s -> s.ref().index()));
            int picked = 0;
            for (ScoredBlock sb : scored) {
                if (picked >= 2) {
                    break;
                }
                BlockRef ref = sb.ref();
                if (sb.score() <= 0 && picked > 0) {
                    break;
                }
                String type = ref.block().blockType();
                if (("TITLE".equals(type) || "HEADING".equals(type)) && picked > 0) {
                    continue;
                }
                citationIndex++;
                String quote = truncate(normalizeSpace(ref.text()), 180);
                Map<String, Object> citation = new LinkedHashMap<>();
                citation.put("index", citationIndex);
                citation.put("documentId", String.valueOf(doc.getId()));
                citation.put("documentName", nullToEmpty(doc.getName()));
                citation.put("pageNo", ref.block().pageNo());
                citation.put("sectionPath", nullToEmpty(ref.block().sectionPath()));
                citation.put("quote", quote);
                citations.add(citation);
                sources.add(new DocumentLlmGenerator.Source(citationIndex, nullToEmpty(doc.getName()),
                        ref.block().pageNo(), nullToEmpty(ref.block().sectionPath()),
                        truncate(normalizeSpace(ref.text()), 600)));
                excerpts.add("根据《" + nullToEmpty(doc.getName()) + "》（第 " + ref.block().pageNo() + " 页）："
                        + quote + "（来源 [" + citationIndex + "]）");
                picked++;
            }
        }

        // B2：优先由大模型按写作指令与参考资料生成初稿；无密钥/失败回落本地模板化初稿
        if (llmGenerator != null && llmGenerator.available()) {
            DocumentLlmGenerator.LlmDraft generated = llmGenerator.generateDraft(instruction, sources,
                    lengthHint, templateId);
            if (generated != null && generated.paragraphs() != null && !generated.paragraphs().isEmpty()) {
                return new DraftContent(generated.paragraphs(), citations, "QWEN", generated.modelName());
            }
        }

        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(truncate("初稿：" + normalizeSpace(instruction), 60));
        paragraphs.add("一、背景与目的");
        paragraphs.add(ensureSentence(instruction));
        paragraphs.add("二、主要内容");
        if (!excerpts.isEmpty()) {
            paragraphs.addAll(excerpts);
        } else {
            paragraphs.add("本初稿仅依据写作指令生成，未引用外部文档；涉及的具体事实、数据与承诺需由撰写人核实后补充。");
        }
        if ("SHORT".equals(lengthHint)) {
            paragraphs.add("三、结论");
            paragraphs.add("以上为初稿内容，请结合实际反馈修改完善后定稿。");
        } else {
            paragraphs.add("三、待确认事项");
            paragraphs.add("请撰写人补充确认：具体时间安排、责任分工、涉及金额或指标口径；引用内容以原文为准。"
                    + (StringUtils.hasText(templateId) ? "（模板 ID：" + templateId + "）" : ""));
            if ("LONG".equals(lengthHint)) {
                paragraphs.add("四、实施建议");
                paragraphs.add("建议按照「准备—执行—复盘」三个阶段推进：明确目标与范围，落实责任人与时间节点，"
                        + "执行结束后对照目标复盘并留存过程记录。");
                paragraphs.add("五、引用来源");
                if (citations.isEmpty()) {
                    paragraphs.add("无外部引用来源。");
                } else {
                    for (Map<String, Object> c : citations) {
                        String section = nullToEmpty((String) c.get("sectionPath"));
                        paragraphs.add("[" + c.get("index") + "] 《" + c.get("documentName") + "》第 "
                                + c.get("pageNo") + " 页" + (section.isEmpty() ? "" : " " + section)
                                + "：" + c.get("quote"));
                    }
                }
            } else {
                paragraphs.add("四、结论");
                paragraphs.add("以上初稿供进一步修改完善，请结合反馈调整后定稿。");
            }
        }
        return new DraftContent(paragraphs, citations, "LOCAL", DocumentLlmGenerator.LOCAL_MODEL);
    }

    private static String ensureSentence(String text) {
        String value = normalizeSpace(text);
        if (value.isEmpty()) {
            return "（未提供具体指令）";
        }
        char last = value.charAt(value.length() - 1);
        if (last == '。' || last == '！' || last == '？' || last == '.' || last == '!' || last == '?') {
            return value;
        }
        return value + "。";
    }

    private static String buildDraftFileName(String instruction, String ext) {
        String shortText = normalizeSpace(instruction)
                .replaceAll("[\\\\/:*?\"<>|]", "")
                .trim();
        if (shortText.length() > 20) {
            shortText = shortText.substring(0, 20);
        }
        if (shortText.isEmpty()) {
            shortText = "文档";
        }
        return "初稿-" + shortText + "." + ext;
    }

    // ================================================================== 公共辅助

    private Document waitForParsed(long documentId, long tenantId, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            Document doc = documentMapper.selectActive(documentId, tenantId);
            if (doc == null) {
                return null;
            }
            String status = doc.getParseStatus();
            if ("PARSED".equals(status) || "FAILED".equals(status)) {
                return doc;
            }
            if (System.currentTimeMillis() >= deadline) {
                throw new AiTaskException("B0100", "document parse timeout",
                        "文档解析超时，请稍后重试。", true);
            }
            try {
                Thread.sleep(200L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AiTaskException("B0001", "task interrupted", "处理被中断，请稍后重试。", true);
            }
        }
    }

    private void failTask(long taskId, long stepId, long tenantId, String stepCode, String agentCode,
                          AiTaskException e) {
        try {
            taskExecution.failStep(tenantId, taskId, stepId, stepCode, agentCode,
                    truncate(e.getMessage(), 500), e.errorCode, e.getMessage());
            taskExecution.failTask(taskId, tenantId, e.errorCode, e.getMessage(), e.userTip, e.retryable);
        } catch (Exception ex) {
            log.warn("mark task failed error, taskId={}", taskId, ex);
        }
    }

    private void submit(String traceId, Runnable runnable) {
        try {
            taskExecutor.execute(() -> {
                if (StringUtils.hasText(traceId)) {
                    MDC.put("traceId", traceId);
                }
                try {
                    runnable.run();
                } catch (Exception e) {
                    log.error("async document task error", e);
                } finally {
                    MDC.remove("traceId");
                }
            });
        } catch (Exception e) {
            log.error("submit document task failed", e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "failed to schedule task: " + e.getMessage());
        }
    }

    private List<ParseBlock> readBlocks(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<ParseBlock> blocks = objectMapper.readValue(json, new TypeReference<List<ParseBlock>>() {
            });
            return blocks == null ? List.of() : blocks;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static List<BlockRef> textBlocks(List<ParseBlock> blocks) {
        List<BlockRef> result = new ArrayList<>();
        int index = 0;
        for (ParseBlock block : blocks) {
            if (block == null || block.text() == null || block.text().isBlank()) {
                continue;
            }
            result.add(new BlockRef(index++, block, normalizeSpace(block.text())));
        }
        return result;
    }

    /** 关键词集合：英文/数字按词，中文按相邻 2 字（bigram） */
    static Set<String> tokens(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (!StringUtils.hasText(text)) {
            return result;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        Matcher wordMatcher = ASCII_WORD.matcher(lower);
        while (wordMatcher.find()) {
            result.add(wordMatcher.group());
        }
        StringBuilder cjk = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (ch >= '\u4e00' && ch <= '\u9fff') {
                cjk.append(ch);
            } else {
                addBigrams(cjk, result);
            }
        }
        addBigrams(cjk, result);
        return result;
    }

    private static void addBigrams(StringBuilder cjk, Set<String> out) {
        for (int i = 0; i + 1 < cjk.length(); i++) {
            out.add(cjk.substring(i, i + 2));
        }
        // 单字关键词也保留，避免“税”这类单字维度完全无法匹配
        if (cjk.length() == 1) {
            out.add(cjk.toString());
        }
        cjk.setLength(0);
    }

    private static int overlap(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (String token : a) {
            if (b.contains(token)) {
                count++;
            }
        }
        return count;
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

    private static String nowGmt() {
        return TimeFormat.gmt(OffsetDateTime.now(ZoneOffset.UTC));
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("sha256 failure", e);
        }
    }

    private record BlockRef(int index, ParseBlock block, String text) {
    }

    private record ScoredBlock(BlockRef ref, int score) {
    }

    private record BlockMatch(int pageNo, String sectionPath, String quote, boolean matched) {
    }

    private record SummaryResult(String summary, List<Map<String, Object>> citations,
                                 String answerMode, String modelName) {
    }

    private record DraftContent(List<String> paragraphs, List<Map<String, Object>> citations,
                                String answerMode, String modelName) {
    }

    private static final class AiTaskException extends RuntimeException {
        private final String errorCode;
        private final String userTip;
        private final boolean retryable;

        AiTaskException(String errorCode, String message, String userTip, boolean retryable) {
            super(message);
            this.errorCode = errorCode;
            this.userTip = userTip;
            this.retryable = retryable;
        }
    }
}
