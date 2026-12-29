package com.yushou.api.conversation.service.impl;

import com.yushou.api.conversation.service.ChatAccessService;
import com.yushou.api.conversation.service.ConversationMessageService;

import com.yushou.common.api.TraceContext;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.conversation.dto.SendMessageRequest;
import com.yushou.api.conversation.dto.SendMessageRequest.AttachmentRef;
import com.yushou.api.conversation.dto.SendMessageResponse;
import com.yushou.api.conversation.event.ConversationAnswerEventPublisher;
import com.yushou.api.conversation.event.ConversationAnswerFinishedEvent;
import com.yushou.api.conversation.support.ConversationQuerySupport;
import com.yushou.model.entity.Conversation;
import com.yushou.model.entity.ConversationMessage;
import com.yushou.mapper.ConversationMapper;
import com.yushou.mapper.ConversationMessageMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.api.config.AsyncConfig;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.model.entity.Task;
import com.yushou.mapper.TaskMapper;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.api.knowledge.support.KbIds;
import com.yushou.api.knowledge.support.ChunkRelevanceFilter;
import com.yushou.api.knowledge.service.KbSearchService;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.util.SnowflakeIdGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 第九章 9.5 发送消息：校验附件与知识库范围 → 同一事务内写入用户消息与 GENERATING 助手消息（共享 taskId）
 * → 事务提交后异步生成回答（本地抽取式：知识问答走 KbSearchService 检索并带引用；其他场景给出场景提示）
 * → 生成过程写 message.delta / message.completed 事件并增量更新消息内容。
 */
@Service
public class ConversationMessageServiceImpl implements ConversationMessageService {

    private static final Logger log = LoggerFactory.getLogger(ConversationMessageServiceImpl.class);
    private static final int MAX_CONTENT_CHARS = 4000;
    private static final int MAX_ATTACHMENTS = 10;
    private static final int PREVIEW_CHARS = 100;
    /** 追问检索时回看的上一轮用户消息条数 */
    private static final int PREVIOUS_USER_QUERY_LIMIT = 1;
    private static final int DELTA_CHARS = 40;
    private static final int QUOTE_CHARS = 200;
    private static final int MAX_CITATIONS = 5;
    private static final int SEARCH_TOP_K_PER_KB = 5;
    private static final int MAX_KBS = 50;
    private static final String MODEL_NAME = "local-extractive-1.0";
    private static final Set<String> ALLOWED_EXT = Set.of(
            "doc", "docx", "pdf", "ppt", "pptx", "xls", "xlsx", "txt", "md",
            "png", "jpg", "jpeg", "webp", "m4a", "mp3", "wav");

    private final ChatAccessService chatAccess;
    private final ConversationMapper conversationMapper;
    private final ConversationMessageMapper messageMapper;
    private final FileObjectMapper fileObjectMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KbSearchService kbSearchService;
    private final TaskExecutionService taskExecution;
    private final TaskMapper taskMapper;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor taskExecutor;
    private final ConversationAnswerEventPublisher answerEventPublisher;

    public ConversationMessageServiceImpl(ChatAccessService chatAccess,
                                      ConversationMapper conversationMapper,
                                      ConversationMessageMapper messageMapper,
                                      FileObjectMapper fileObjectMapper,
                                      KnowledgeBaseMapper kbMapper,
                                      KbSearchService kbSearchService,
                                      TaskExecutionService taskExecution,
                                      TaskMapper taskMapper,
                                      ObjectMapper objectMapper,
                                      @Qualifier(AsyncConfig.TASK_EXECUTOR) ThreadPoolTaskExecutor taskExecutor,
                                      ConversationAnswerEventPublisher answerEventPublisher) {
        this.chatAccess = chatAccess;
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.fileObjectMapper = fileObjectMapper;
        this.kbMapper = kbMapper;
        this.kbSearchService = kbSearchService;
        this.taskExecution = taskExecution;
        this.taskMapper = taskMapper;
        this.objectMapper = objectMapper;
        this.taskExecutor = taskExecutor;
        this.answerEventPublisher = answerEventPublisher;
    }

    @Override
    @Transactional
    public SendMessageResponse send(String conversationIdRaw, SendMessageRequest request) {
        return doSend(chatAccess.requireUser(), conversationIdRaw, request);
    }

    @Override
    @Transactional
    public SendMessageResponse sendAs(UserPrincipal user, String conversationIdRaw, SendMessageRequest request) {
        if (user == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "user is required");
        }
        return doSend(user, conversationIdRaw, request);
    }

    /** send / sendAs 共用主体；事务由入口方法上的 @Transactional 开启（sendAs 会加入通道侧外层事务） */
    private SendMessageResponse doSend(UserPrincipal user, String conversationIdRaw, SendMessageRequest request) {
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        Conversation conversation = chatAccess.requireOwned(tenantId, userId, conversationIdRaw);

        String content = request == null || request.content() == null ? "" : request.content().trim();
        if (content.length() > MAX_CONTENT_CHARS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "content must be at most 4000 characters");
        }
        List<AttachmentRef> attachmentRefs = request == null || request.attachments() == null
                ? List.of() : request.attachments();
        if (attachmentRefs.size() > MAX_ATTACHMENTS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "attachments must contain at most 10 items");
        }
        List<Map<String, Object>> attachmentsMeta = new ArrayList<>();
        Set<Long> seenFileIds = new LinkedHashSet<>();
        for (AttachmentRef ref : attachmentRefs) {
            if (ref == null) {
                throw new BizException(ErrorCode.PARAM_MISSING, "attachments item is required");
            }
            long fileId = chatAccess.parseId(ref.fileId(), "attachments.fileId");
            if (!seenFileIds.add(fileId)) {
                continue;
            }
            FileObject file = fileObjectMapper.selectActive(fileId, tenantId);
            if (file == null || file.getUploaderId() == null || file.getUploaderId() != userId) {
                throw new BizException(ErrorCode.DATA_FORBIDDEN, "attachment is not accessible to current user: " + fileId);
            }
            if (!"AVAILABLE".equals(file.getStatus())) {
                throw new BizException(ErrorCode.DATA_FORBIDDEN, "attachment is not available: " + fileId);
            }
            String ext = extensionOf(file.getName());
            if (!ALLOWED_EXT.contains(ext)) {
                throw new BizException(ErrorCode.UNSUPPORTED_MEDIA, "unsupported attachment type: " + ext);
            }
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("fileId", String.valueOf(fileId));
            meta.put("name", nullToEmpty(file.getName()));
            meta.put("mimeType", nullToEmpty(file.getMimeType()));
            meta.put("sizeBytes", file.getSizeBytes() == null ? 0L : file.getSizeBytes());
            attachmentsMeta.add(meta);
        }
        if (content.isEmpty() && attachmentsMeta.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "content and attachments cannot both be empty");
        }

        List<Long> requestKbIds = chatAccess.validateKbs(tenantId, user, request == null ? null : request.knowledgeBaseIds());
        List<Long> kbScope = requestKbIds.isEmpty() ? parseKbIds(conversation.getKbIds()) : requestKbIds;
        String sceneHint = chatAccess.normalizeScene(request == null ? null : request.sceneHint(), true);
        String scene = sceneHint != null ? sceneHint : routeScene(content, attachmentsMeta);
        String agentCode = agentCodeOf(scene);

        long taskId = SnowflakeIdGenerator.nextId();
        long userMessageId = SnowflakeIdGenerator.nextId();
        long assistantMessageId = SnowflakeIdGenerator.nextId();

        // 本会话上一轮用户问题（当前消息尚未落库，查到的是更早的 USER 消息，时间倒序取最近一条）
        List<String> priorUserContents = messageMapper.selectRecentUserContents(
                tenantId, conversation.getId(), PREVIOUS_USER_QUERY_LIMIT);
        String previousUserContent = priorUserContents == null ? "" : priorUserContents.stream()
                .filter(StringUtils::hasText).map(String::trim).findFirst().orElse("");

        String preview = truncate(content.isEmpty() && !attachmentsMeta.isEmpty()
                ? "[附件] " + attachmentsMeta.get(0).get("name") : content, PREVIEW_CHARS);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("text", content);
        input.put("attachments", attachmentRefs.stream()
                .map(a -> a == null ? "" : String.valueOf(a.fileId())).toList());
        input.put("sceneHint", scene);
        taskExecution.createTask(taskId, tenantId, userId, scene, truncate("对话回答：" + preview, 128),
                conversation.getId(), userMessageId, input, List.of("SUPERVISOR", agentCode));

        ConversationMessage userMessage = new ConversationMessage();
        userMessage.setId(userMessageId);
        userMessage.setTenantId(tenantId);
        userMessage.setConversationId(conversation.getId());
        userMessage.setUserId(userId);
        userMessage.setRole("USER");
        userMessage.setStatus("COMPLETED");
        userMessage.setContent(content);
        userMessage.setTaskId(taskId);
        userMessage.setCitations("[]");
        userMessage.setAttachments(toJson(attachmentsMeta));
        userMessage.setFinishReason("STOP");
        userMessage.setError("{}");
        userMessage.setElapsedMs(0L);
        userMessage.setModelName("");
        messageMapper.insertMessage(userMessage);

        ConversationMessage assistantMessage = new ConversationMessage();
        assistantMessage.setId(assistantMessageId);
        assistantMessage.setTenantId(tenantId);
        assistantMessage.setConversationId(conversation.getId());
        assistantMessage.setUserId(userId);
        assistantMessage.setRole("ASSISTANT");
        assistantMessage.setStatus("GENERATING");
        assistantMessage.setContent("");
        assistantMessage.setTaskId(taskId);
        assistantMessage.setCitations("[]");
        assistantMessage.setAttachments("[]");
        assistantMessage.setFinishReason("");
        assistantMessage.setError("{}");
        assistantMessage.setElapsedMs(0L);
        assistantMessage.setModelName("");
        messageMapper.insertMessage(assistantMessage);

        conversationMapper.updateAfterMessage(conversation.getId(), tenantId, preview, scene,
                requestKbIds.isEmpty() ? null : toJson(requestKbIds.stream().map(String::valueOf).toList()));

        String traceId = TraceContext.currentOrNew();
        AnswerContext ctx = new AnswerContext(taskId, tenantId, userId, conversation.getId(),
                userMessageId, assistantMessageId, scene, content, previousUserContent,
                new ArrayList<>(attachmentsMeta), kbScope, user, traceId);
        boolean docScene = "DOCUMENT_PROCESSING".equals(scene);
        submitAfterCommit(traceId, () -> runAnswer(ctx, docScene));

        return new SendMessageResponse(String.valueOf(userMessageId), String.valueOf(assistantMessageId),
                String.valueOf(taskId), "CREATED");
    }

    // ------------------------------------------------------------------ 异步回答生成

    private void runAnswer(AnswerContext ctx, boolean docScene) {
        long startNanos = System.nanoTime();
        long taskId = ctx.taskId();
        long tenantId = ctx.tenantId();
        long stepId = -1L;
        String stepCode = stepCodeOf(ctx.scene());
        String agentCode = agentCodeOf(ctx.scene());
        String stepName = stepNameOf(ctx.scene());
        try {
            taskExecution.markPlanning(taskId, tenantId, 5);
            stepId = taskExecution.addStep(tenantId, taskId, 1, stepCode, stepName, agentCode,
                    truncate("场景：" + ctx.scene() + "；问题：" + ctx.content(), 500));
            taskExecution.markRunning(taskId, tenantId, 10, stepCode);
            taskExecution.startStep(tenantId, taskId, stepId, stepCode, agentCode);
            if (isTaskCancelled(taskId, tenantId)) {
                markCancelled(ctx, "", elapsedMs(startNanos));
                return;
            }

            Answer answer = buildAnswer(ctx, docScene);
            if (isTaskCancelled(taskId, tenantId)) {
                markCancelled(ctx, "", elapsedMs(startNanos));
                return;
            }

            // 流式输出：按固定长度切片，写 message.delta 事件并增量更新消息内容；取消后保留已输出片段
            String full = answer.content();
            StringBuilder emitted = new StringBuilder();
            int seq = 0;
            int pos = 0;
            while (pos < full.length()) {
                if (isTaskCancelled(taskId, tenantId)) {
                    markCancelled(ctx, emitted.toString(), elapsedMs(startNanos));
                    return;
                }
                int end = Math.min(full.length(), pos + DELTA_CHARS);
                if (end < full.length() && Character.isHighSurrogate(full.charAt(end - 1))) {
                    end++;
                }
                String delta = full.substring(pos, end);
                pos = end;
                seq++;
                emitted.append(delta);
                long elapsed = elapsedMs(startNanos);
                messageMapper.updateGeneratingContent(ctx.assistantMessageId(), tenantId, emitted.toString(), elapsed);
                Map<String, Object> deltaData = new LinkedHashMap<>();
                deltaData.put("taskId", String.valueOf(taskId));
                deltaData.put("messageId", String.valueOf(ctx.assistantMessageId()));
                deltaData.put("delta", delta);
                deltaData.put("seq", seq);
                taskExecution.appendEvent(tenantId, taskId, "message.delta", deltaData);
            }
            if (isTaskCancelled(taskId, tenantId)) {
                markCancelled(ctx, emitted.toString(), elapsedMs(startNanos));
                return;
            }

            long elapsed = elapsedMs(startNanos);
            String citationsJson = toJson(answer.citations());
            messageMapper.completeMessage(ctx.assistantMessageId(), tenantId, full, citationsJson,
                    "STOP", elapsed, MODEL_NAME);

            Map<String, Object> completedData = new LinkedHashMap<>();
            completedData.put("taskId", String.valueOf(taskId));
            completedData.put("messageId", String.valueOf(ctx.assistantMessageId()));
            completedData.put("content", full);
            completedData.put("finishReason", "STOP");
            completedData.put("citations", answer.citations());
            taskExecution.appendEvent(tenantId, taskId, "message.completed", completedData);

            taskExecution.completeStep(tenantId, taskId, stepId, stepCode, agentCode,
                    "已生成回答（" + full.length() + " 字，引用 " + answer.citations().size() + " 条）");
            Map<String, Object> outputRefs = new LinkedHashMap<>();
            outputRefs.put("conversationId", String.valueOf(ctx.conversationId()));
            outputRefs.put("userMessageId", String.valueOf(ctx.userMessageId()));
            outputRefs.put("assistantMessageId", String.valueOf(ctx.assistantMessageId()));
            outputRefs.put("scene", ctx.scene());
            taskExecution.completeTask(taskId, tenantId, truncate(full, 500), outputRefs);
            publishFinished(ctx, "COMPLETED", full, answer.citations(), "STOP", "");
        } catch (Exception e) {
            log.warn("generate chat answer failed, taskId={}", taskId, e);
            long elapsed = elapsedMs(startNanos);
            String errorCode = "B0001";
            String errorMessage = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 500);
            String userTip = "回答生成失败，请稍后重试。";
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("errorCode", errorCode);
            error.put("errorMessage", errorMessage);
            error.put("userTip", userTip);
            try {
                messageMapper.failMessage(ctx.assistantMessageId(), tenantId, toJson(error), elapsed);
                if (stepId > 0) {
                    taskExecution.failStep(tenantId, taskId, stepId, stepCode, agentCode,
                            errorMessage, errorCode, errorMessage);
                }
                taskExecution.failTask(taskId, tenantId, errorCode, errorMessage, userTip, true);
                publishFinished(ctx, "FAILED", "", List.of(), "ERROR", userTip);
            } catch (Exception ex) {
                log.warn("mark chat answer failed error, taskId={}", taskId, ex);
            }
        }
    }

    /** 任务被用户取消：不再输出后续内容，保留已生成片段并把消息标记为 CANCELLED */
    private boolean isTaskCancelled(long taskId, long tenantId) {
        Task task = taskMapper.selectTaskById(taskId, tenantId);
        return task != null && "CANCELLED".equals(task.getStatus());
    }

    private void markCancelled(AnswerContext ctx, String partialContent, long elapsedMs) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("errorCode", "CANCELLED");
        error.put("errorMessage", "cancelled by user");
        error.put("userTip", "已停止生成。");
        messageMapper.cancelMessage(ctx.assistantMessageId(), ctx.tenantId(),
                partialContent == null ? "" : partialContent, toJson(error), elapsedMs);
    }

    /** 终态事件：供飞书等外部通道回复；任何异常只记 WARN，不影响任务/消息已落定的终态（取消路径不发布） */
    private void publishFinished(AnswerContext ctx, String status, String content,
                                 List<Map<String, Object>> citations, String finishReason, String userTip) {
        try {
            answerEventPublisher.publish(new ConversationAnswerFinishedEvent(
                    ctx.tenantId(), ctx.userId(), ctx.conversationId(), ctx.assistantMessageId(),
                    status,
                    content == null ? "" : content,
                    citations == null ? List.of() : citations,
                    finishReason == null ? "" : finishReason,
                    userTip == null ? "" : userTip,
                    ctx.traceId() == null ? "" : ctx.traceId()));
        } catch (Exception e) {
            log.warn("publish conversation answer event failed, messageId={}", ctx.assistantMessageId(), e);
        }
    }

    private Answer buildAnswer(AnswerContext ctx, boolean docScene) {
        if (docScene) {
            return buildDocumentSceneAnswer(ctx);
        }
        if ("KNOWLEDGE_QA".equals(ctx.scene()) || "GENERAL".equals(ctx.scene())) {
            return buildKnowledgeAnswer(ctx);
        }
        String text;
        switch (ctx.scene()) {
            case "MEETING_MINUTES" -> text = "已识别为会议纪要场景。会议纪要需要先创建会议并上传录音或关联转写，"
                    + "再生成结构化纪要与分发确认；当前对话仅记录你的请求，请前往会议纪要入口完成后续操作。";
            case "SCHEDULE_MANAGEMENT" -> text = "已识别为日程管理场景。日程/会议安排、提醒与冲突检查需要通过日程管理入口提交，"
                    + "系统会在后台创建对应任务并在需要确认时通过确认单完成。";
            case "TASK_COLLABORATION" -> text = "已识别为任务协作场景。待办与任务分派需要通过任务协作入口创建并指定负责人、截止时间，"
                    + "当前对话已记录你的需求描述。";
            default -> text = "已收到你的消息，但暂未匹配到可处理的场景。请补充更具体的描述，或从对应功能入口发起操作。";
        }
        return new Answer(text, List.of());
    }

    private Answer buildDocumentSceneAnswer(AnswerContext ctx) {
        StringBuilder sb = new StringBuilder();
        if (!ctx.attachments().isEmpty()) {
            sb.append("已收到 ").append(ctx.attachments().size()).append(" 个附件：");
            List<String> names = new ArrayList<>();
            for (Map<String, Object> meta : ctx.attachments()) {
                names.add(String.valueOf(meta.get("name")));
            }
            sb.append(String.join("、", names)).append("。\n");
            if (StringUtils.hasText(ctx.content())) {
                sb.append("你的说明：").append(truncate(ctx.content(), 300)).append("\n");
            }
            sb.append("文档处理入口支持上传解析、摘要、多文档比对与初稿生成；请通过对应接口/页面发起，"
                    + "处理结果会记录在任务中并可下载导出。");
        } else {
            sb.append("已识别为文档处理场景。请先通过「文档处理」入口上传文档（支持 doc/docx/pdf/ppt/pptx/xls/xlsx/txt/md 等），"
                    + "再发起摘要、比对或初稿生成；当前对话已记录你的需求描述。");
            if (StringUtils.hasText(ctx.content())) {
                sb.append("\n需求描述：").append(truncate(ctx.content(), 300));
            }
        }
        return new Answer(sb.toString(), List.of());
    }

    private Answer buildKnowledgeAnswer(AnswerContext ctx) {
        String query = ctx.content() == null ? "" : ctx.content().trim();
        if (query.isEmpty()) {
            String text = "已收到你上传的 " + ctx.attachments().size()
                    + " 个附件。请在消息中补充具体问题，我会基于可访问的知识库内容作答。";
            return new Answer(text, List.of());
        }
        List<KnowledgeBase> kbs = resolveSearchKbs(ctx);
        String previous = ctx.previousUserContent() == null ? "" : ctx.previousUserContent().trim();
        List<SearchChunk> ranked = List.of();
        boolean usedContext = false;
        // 追问优先合并上一轮用户问题检索（无结果再用当前问题兜底）；普通问题先当前问题，无结果再合并兜底
        for (String candidate : ConversationQuerySupport.searchCandidates(query, previous)) {
            ranked = searchKnowledgeChunks(ctx, kbs, candidate);
            if (!ranked.isEmpty()) {
                usedContext = !candidate.equals(query);
                break;
            }
        }

        if (ranked.isEmpty()) {
            String text = "未在可检索的知识库范围内找到与该问题直接相关的内容。建议：\n"
                    + "1. 补充更具体的关键词或换一种问法；\n"
                    + "2. 确认相关文档已上传到知识库并完成解析入索引；\n"
                    + "3. 如需调整检索范围，可在提问时指定 knowledgeBaseIds 或联系知识库管理员确认访问权限。";
            return new Answer(text, List.of());
        }

        List<Map<String, Object>> citations = new ArrayList<>();
        StringBuilder sb = new StringBuilder(usedContext
                ? "结合上文「" + truncate(previous, 30) + "」理解你的追问，整理如下：\n"
                : "根据知识库检索结果，整理如下：\n");
        int index = 1;
        for (SearchChunk chunk : ranked) {
            String quote = truncate(normalizeSpace(chunk.content()), QUOTE_CHARS);
            Map<String, Object> citation = new LinkedHashMap<>();
            citation.put("index", index);
            citation.put("documentId", nullToEmpty(chunk.documentId()));
            citation.put("documentName", nullToEmpty(chunk.documentName()));
            citation.put("chunkId", nullToEmpty(chunk.chunkId()));
            citation.put("pageNo", chunk.pageNo());
            citation.put("sectionPath", nullToEmpty(chunk.sectionPath()));
            citation.put("quote", quote);
            citation.put("effectiveDate", nullToEmpty(chunk.effectiveDate()));
            citations.add(citation);

            String section = normalizeSpace(chunk.sectionPath());
            sb.append(index).append(". ").append(quote)
                    .append("（来源：《").append(nullToEmpty(chunk.documentName())).append("》第 ")
                    .append(chunk.pageNo()).append(" 页")
                    .append(section.isEmpty() ? "" : " " + section)
                    .append(" [").append(index).append("]）\n");
            index++;
        }
        sb.append("\n以上内容均来自你可访问的知识库文档，请以原文为准。");
        return new Answer(sb.toString(), citations);
    }

    /** 按给定检索词在可访问知识库内召回、合并、过滤排序（单个库检索失败跳过，不影响其他库） */
    private List<SearchChunk> searchKnowledgeChunks(AnswerContext ctx, List<KnowledgeBase> kbs, String query) {
        Map<String, SearchChunk> merged = new LinkedHashMap<>();
        for (KnowledgeBase kb : kbs) {
            List<SearchChunk> chunks;
            try {
                chunks = kbSearchService.searchForUser(ctx.user(), kb, query, SEARCH_TOP_K_PER_KB);
            } catch (Exception e) {
                log.warn("kb search failed in chat, kbId={}", kb.getId(), e);
                continue;
            }
            for (SearchChunk chunk : chunks) {
                if (chunk == null || !StringUtils.hasText(chunk.content())) {
                    continue;
                }
                if (chunk.chunkId() == null) {
                    continue;
                }
                merged.putIfAbsent(chunk.chunkId(), chunk);
            }
        }
        return ChunkRelevanceFilter.filterAndRank(query, merged.values(), MAX_CITATIONS);
    }

    private List<KnowledgeBase> resolveSearchKbs(AnswerContext ctx) {
        List<KnowledgeBase> result = new ArrayList<>();
        if (!ctx.kbScope().isEmpty()) {
            for (Long kbId : ctx.kbScope()) {
                if (result.size() >= MAX_KBS) {
                    break;
                }
                KnowledgeBase kb = kbMapper.selectActive(kbId, ctx.tenantId());
                if (kb != null && Boolean.TRUE.equals(kb.getEnabled())) {
                    result.add(kb);
                }
            }
            return result;
        }
        List<KnowledgeBase> visible = kbMapper.selectVisible(ctx.tenantId(), ctx.userId(),
                String.valueOf(ctx.userId()), ctx.user().deptId(), List.copyOf(ctx.user().roles()),
                null, null, true, "updatedAt", "DESC", MAX_KBS, 0);
        if (visible != null) {
            for (KnowledgeBase kb : visible) {
                if (kb != null && Boolean.TRUE.equals(kb.getEnabled())) {
                    result.add(kb);
                }
            }
        }
        return result;
    }

    // ------------------------------------------------------------------ helpers

    /** AUTO 场景路由：附件优先走文档处理，其余按关键词判断，默认知识问答 */
    private static String routeScene(String content, List<Map<String, Object>> attachments) {
        if (!attachments.isEmpty()) {
            return "DOCUMENT_PROCESSING";
        }
        String text = content == null ? "" : content.toLowerCase(Locale.ROOT);
        if (text.contains("会议纪要") || text.contains("纪要") || text.contains("转写")) {
            return "MEETING_MINUTES";
        }
        if (text.contains("日程") || text.contains("会议室") || text.contains("约个会") || text.contains("安排会议")) {
            return "SCHEDULE_MANAGEMENT";
        }
        if (text.contains("待办") || text.contains("任务分派") || text.contains("指派")) {
            return "TASK_COLLABORATION";
        }
        if (text.contains("摘要") || text.contains("文档对比") || text.contains("比对") || text.contains("起草")) {
            return "DOCUMENT_PROCESSING";
        }
        return "KNOWLEDGE_QA";
    }

    private static String agentCodeOf(String scene) {
        return switch (scene) {
            case "MEETING_MINUTES" -> "MEETING_AGENT";
            case "SCHEDULE_MANAGEMENT" -> "SCHEDULE_AGENT";
            case "TASK_COLLABORATION" -> "TASK_AGENT";
            case "DOCUMENT_PROCESSING" -> "DOCUMENT_AGENT";
            default -> "KNOWLEDGE_QA_AGENT";
        };
    }

    private static String stepCodeOf(String scene) {
        return switch (scene) {
            case "MEETING_MINUTES" -> "ROUTE_MEETING_MINUTES";
            case "SCHEDULE_MANAGEMENT" -> "ROUTE_SCHEDULE_MANAGEMENT";
            case "TASK_COLLABORATION" -> "ROUTE_TASK_COLLABORATION";
            case "DOCUMENT_PROCESSING" -> "ROUTE_DOCUMENT_PROCESSING";
            default -> "RETRIEVE_AND_ANSWER";
        };
    }

    private static String stepNameOf(String scene) {
        return switch (scene) {
            case "MEETING_MINUTES" -> "会议纪要场景处理";
            case "SCHEDULE_MANAGEMENT" -> "日程管理场景处理";
            case "TASK_COLLABORATION" -> "任务协作场景处理";
            case "DOCUMENT_PROCESSING" -> "文档处理场景处理";
            default -> "检索知识库并生成回答";
        };
    }

    private List<Long> parseKbIds(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<String> raw = objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
            if (raw == null) {
                return List.of();
            }
            List<Long> ids = new ArrayList<>();
            for (String item : raw) {
                if (!StringUtils.hasText(item)) {
                    continue;
                }
                try {
                    ids.add(Long.parseLong(item.trim()));
                } catch (NumberFormatException ignored) {
                    // 忽略非法历史数据
                }
            }
            return ids;
        } catch (Exception e) {
            return List.of();
        }
    }

    private void submitAfterCommit(String traceId, Runnable runnable) {
        Runnable safe = () -> {
            try {
                taskExecutor.execute(() -> {
                    if (StringUtils.hasText(traceId)) {
                        MDC.put("traceId", traceId);
                    }
                    try {
                        runnable.run();
                    } catch (Exception e) {
                        log.error("async chat answer task error", e);
                    } finally {
                        MDC.remove("traceId");
                    }
                });
            } catch (Exception e) {
                log.error("submit chat answer task failed", e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safe.run();
                }
            });
        } else {
            safe.run();
        }
    }

    private static String extensionOf(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json serialize failed", e);
        }
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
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

    private record Answer(String content, List<Map<String, Object>> citations) {
    }

    private record AnswerContext(long taskId, long tenantId, long userId, long conversationId,
                                 long userMessageId, long assistantMessageId, String scene,
                                 String content, String previousUserContent,
                                 List<Map<String, Object>> attachments,
                                 List<Long> kbScope, UserPrincipal user, String traceId) {
    }
}
