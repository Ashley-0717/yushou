package com.yushou.api.conversation.service;

import com.yushou.api.config.QwenProperties;
import com.yushou.common.exception.BizException;
import com.yushou.api.conversation.dto.SendMessageRequest;
import com.yushou.api.conversation.dto.SendMessageResponse;
import com.yushou.api.conversation.event.ConversationAnswerEventPublisher;
import com.yushou.api.conversation.event.ConversationAnswerFinishedEvent;
import com.yushou.api.conversation.service.impl.ConversationMessageServiceImpl;
import com.yushou.api.conversation.support.KnowledgeQaGenerator;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.api.knowledge.service.KbSearchService;
import com.yushou.api.safety.ContentSafetyBlockedException;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.supervisor.RouteDecision;
import com.yushou.api.supervisor.SupervisorRouter;
import com.yushou.api.llm.service.QwenService;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.mapper.ConversationMapper;
import com.yushou.mapper.ConversationMessageMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.model.entity.Conversation;
import com.yushou.model.entity.ConversationMessage;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.model.entity.Task;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A3 Task 2：9.5 会话知识问答接入 LLM 生成段后的接线契约。
 * 覆盖：QWEN/LOCAL 模型标识透传（completeMessage/completed 事件/outputRefs）、
 * 未找到文案不变、取消保留片段、非知识场景文案不变。
 */
class ConversationMessageServiceImplTest {

    private static final UserPrincipal ACTOR = new UserPrincipal("200", "100", "300", "林晓彤",
            "a@example.com", Set.of("EMPLOYEE"), Set.of(), 0);
    private static final long TENANT_ID = 100L;

    private ChatAccessService chatAccess;
    private ConversationMapper conversationMapper;
    private ConversationMessageMapper messageMapper;
    private FileObjectMapper fileObjectMapper;
    private KnowledgeBaseMapper kbMapper;
    private KbSearchService kbSearchService;
    private TaskExecutionService taskExecution;
    private TaskMapper taskMapper;
    private ThreadPoolTaskExecutor taskExecutor;
    private QwenService qwenService;
    private QwenProperties qwenProperties;
    private ConversationAnswerEventPublisher answerEventPublisher;
    private SupervisorRouter supervisorRouter;
    private ConversationMessageServiceImpl service;
    private final AtomicReference<Runnable> submitted = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        chatAccess = mock(ChatAccessService.class);
        conversationMapper = mock(ConversationMapper.class);
        messageMapper = mock(ConversationMessageMapper.class);
        fileObjectMapper = mock(FileObjectMapper.class);
        kbMapper = mock(KnowledgeBaseMapper.class);
        kbSearchService = mock(KbSearchService.class);
        taskExecution = mock(TaskExecutionService.class);
        taskMapper = mock(TaskMapper.class);
        taskExecutor = mock(ThreadPoolTaskExecutor.class);
        answerEventPublisher = mock(ConversationAnswerEventPublisher.class);
        supervisorRouter = mock(SupervisorRouter.class);
        // A1 总调度：AUTO（sceneHint=null）默认路由到知识问答；显式场景原样透传
        when(supervisorRouter.route(anyString(), anyBoolean(), any())).thenAnswer(inv -> {
            String hint = inv.getArgument(2);
            String scene = (hint != null && !hint.isBlank()) ? hint : "KNOWLEDGE_QA";
            return RouteDecision.routed(scene, 1.0, RouteDecision.SOURCE_EXPLICIT);
        });
        qwenService = mock(QwenService.class);
        qwenProperties = new QwenProperties();
        qwenProperties.setApiKey("test-key");
        submitted.set(null);
        doAnswer(inv -> {
            submitted.set(inv.getArgument(0));
            return null;
        }).when(taskExecutor).execute(any(Runnable.class));

        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwenService, qwenProperties);
        service = new ConversationMessageServiceImpl(chatAccess, supervisorRouter, conversationMapper,
                messageMapper, fileObjectMapper, kbMapper, kbSearchService, taskExecution, taskMapper,
                new ObjectMapper(), taskExecutor, answerEventPublisher, generator);

        Conversation conversation = new Conversation();
        conversation.setId(900L);
        conversation.setTenantId(TENANT_ID);
        conversation.setUserId(200L);
        when(chatAccess.requireUser()).thenReturn(ACTOR);
        when(chatAccess.requireOwned(TENANT_ID, 200L, "900")).thenReturn(conversation);
        when(chatAccess.parseId(anyString(), eq("messageId")))
                .thenAnswer(inv -> Long.parseLong(inv.getArgument(0)));
        when(chatAccess.validateKbs(anyLong(), any(), any())).thenReturn(List.of());
        when(chatAccess.normalizeScene(any(), eq(true))).thenReturn(null);

        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(1L);
        kb.setTenantId(TENANT_ID);
        kb.setEnabled(true);
        when(kbMapper.selectVisible(anyLong(), anyLong(), any(), any(), any(), any(), any(),
                any(), any(), any(), anyInt(), anyLong())).thenReturn(List.of(kb));

        Task running = new Task();
        running.setStatus("RUNNING");
        when(taskMapper.selectTaskById(anyLong(), eq(TENANT_ID))).thenReturn(running);
        when(taskExecution.addStep(anyLong(), anyLong(), anyInt(), anyString(), anyString(),
                anyString(), anyString())).thenReturn(101L);
    }

    private void stubSearchHit() {
        SearchChunk chunk = new SearchChunk("c1", "d1", "差旅管理办法", 3, "第二章 住宿",
                "住宿标准：每晚不超过 500 元，凭票报销。", "0.9", "2026-01-01", "L2", "2026-01-02");
        when(kbSearchService.searchForUser(eq(ACTOR), any(KnowledgeBase.class), anyString(), eq(5)))
                .thenReturn(List.of(chunk));
    }

    private void sendAndRun() {
        service.send("900", new SendMessageRequest("住宿标准是多少", null, null, null));
        assertThat(submitted.get()).isNotNull();
        submitted.get().run();
    }

    private Map<String, Object> captureOutputRefs() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).completeTask(anyLong(), eq(TENANT_ID), anyString(), captor.capture());
        return captor.getValue();
    }

    private Map<String, Object> captureCompletedData() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).appendEvent(eq(TENANT_ID), anyLong(), eq("message.completed"), captor.capture());
        return captor.getValue();
    }

    private String captureCompletedContent() {
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(messageMapper).completeMessage(anyLong(), eq(TENANT_ID), content.capture(), anyString(),
                eq("STOP"), anyLong(), anyString());
        return content.getValue();
    }

    @Test
    void qwenPathPropagatesModelAndMode() {
        stubSearchHit();
        when(qwenService.chat(any())).thenReturn(new QwenChatResult(
                "住宿标准每晚不超过 500 元[1]。", "qwen-plus", "stop", QwenChatResult.TokenUsage.ZERO, 10L, false));

        sendAndRun();

        verify(messageMapper).completeMessage(anyLong(), eq(TENANT_ID), anyString(), anyString(),
                eq("STOP"), anyLong(), eq("qwen-plus"));
        // 正文即模型回答（含合法引用标记），不再追加「参考来源」文本块
        assertThat(captureCompletedContent()).isEqualTo("住宿标准每晚不超过 500 元[1]。");
        assertThat(captureOutputRefs()).containsEntry("answerMode", "QWEN").containsEntry("modelName", "qwen-plus");
        assertThat(captureCompletedData()).containsEntry("answerMode", "QWEN").containsEntry("modelName", "qwen-plus");
    }

    @Test
    void noKeyLocalPathKeepsExtractiveModel() {
        stubSearchHit();
        qwenProperties.setApiKey("");

        sendAndRun();

        verify(messageMapper).completeMessage(anyLong(), eq(TENANT_ID), anyString(), anyString(),
                eq("STOP"), anyLong(), eq("local-extractive-1.0"));
        assertThat(captureCompletedContent()).startsWith("根据知识库检索结果，整理如下：");
        assertThat(captureOutputRefs()).containsEntry("answerMode", "LOCAL")
                .containsEntry("modelName", "local-extractive-1.0");
        verify(qwenService, never()).chat(any());
    }

    @Test
    void emptyRankedKeepsNotFoundText() {
        when(kbSearchService.searchForUser(eq(ACTOR), any(KnowledgeBase.class), anyString(), eq(5)))
                .thenReturn(List.of());

        sendAndRun();

        assertThat(captureCompletedContent()).contains("未在可检索的知识库范围内找到");
        verify(messageMapper).completeMessage(anyLong(), eq(TENANT_ID), anyString(), eq("[]"),
                eq("STOP"), anyLong(), eq("local-extractive-1.0"));
        assertThat(captureOutputRefs()).containsEntry("answerMode", "LOCAL");
        verify(qwenService, never()).chat(any());
    }

    @Test
    void cancelledBeforeGenerationMarksCancelled() {
        stubSearchHit();
        Task cancelled = new Task();
        cancelled.setStatus("CANCELLED");
        when(taskMapper.selectTaskById(anyLong(), eq(TENANT_ID))).thenReturn(cancelled);

        sendAndRun();

        verify(messageMapper).cancelMessage(anyLong(), eq(TENANT_ID), anyString(), anyString(), anyLong());
        verify(messageMapper, never()).completeMessage(anyLong(), anyLong(), anyString(), anyString(),
                anyString(), anyLong(), anyString());
    }

    @Test
    void cancelledDuringModelCallMarksCancelledWithoutCompleting() {
        stubSearchHit();
        Task cancelled = new Task();
        cancelled.setStatus("CANCELLED");
        when(qwenService.chat(any())).thenAnswer(inv -> {
            // 模拟模型调用耗时期间用户取消：调用返回后任务已变为 CANCELLED
            when(taskMapper.selectTaskById(anyLong(), eq(TENANT_ID))).thenReturn(cancelled);
            return new QwenChatResult("住宿标准每晚不超过 500 元[1]。", "qwen-plus", "stop",
                    QwenChatResult.TokenUsage.ZERO, 10L, false);
        });

        sendAndRun();

        // 生成后检查点：保留已输出片段为空、消息标记取消，不得 completeMessage / message.completed / completeTask
        verify(messageMapper).cancelMessage(anyLong(), eq(TENANT_ID), eq(""), anyString(), anyLong());
        verify(messageMapper, never()).completeMessage(anyLong(), anyLong(), anyString(), anyString(),
                anyString(), anyLong(), anyString());
        verify(taskExecution, never()).appendEvent(anyLong(), anyLong(), eq("message.completed"), any());
        verify(taskExecution, never()).completeTask(anyLong(), anyLong(), anyString(), any());
    }

    @Test
    void scheduleSceneCannedTextUnchanged() {
        when(chatAccess.normalizeScene(any(), eq(true))).thenReturn("SCHEDULE_MANAGEMENT");

        sendAndRun();

        assertThat(captureCompletedContent()).isEqualTo("已识别为日程管理场景。日程/会议安排、提醒与冲突检查需要通过日程管理入口提交，"
                + "系统会在后台创建对应任务并在需要确认时通过确认单完成。");
        verify(messageMapper).completeMessage(anyLong(), eq(TENANT_ID), anyString(), eq("[]"),
                eq("STOP"), anyLong(), eq("local-extractive-1.0"));
        assertThat(captureOutputRefs()).containsEntry("answerMode", "LOCAL");
        verify(qwenService, never()).chat(any());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void followUpQueryPassesPreviousQuestionToGenerator() {
        when(messageMapper.selectRecentUserContents(eq(TENANT_ID), eq(900L), anyInt()))
                .thenReturn(List.of("住宿标准是多少"));
        stubSearchHit();
        when(qwenService.chat(any())).thenReturn(new QwenChatResult(
                "报销上限为每晚 500 元[1]。", "qwen-plus", "stop", QwenChatResult.TokenUsage.ZERO, 10L, false));

        service.send("900", new SendMessageRequest("那它的报销上限呢", null, null, null));
        assertThat(submitted.get()).isNotNull();
        submitted.get().run();

        ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass((Class) List.class);
        verify(qwenService).chat(captor.capture());
        String userPrompt = String.valueOf(captor.getValue().get(1).get("content"));
        assertThat(userPrompt).contains("（上文问题：住宿标准是多少）那它的报销上限呢");
    }

    @Test
    void followUpQueryMergesPreviousQuestionIntoSupervisorInput() {
        when(messageMapper.selectRecentUserContents(eq(TENANT_ID), eq(900L), anyInt()))
                .thenReturn(List.of("差旅住宿标准是多少"));

        service.send("900", new SendMessageRequest("那它呢？", null, null, null));

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(supervisorRouter).route(captor.capture(), anyBoolean(), any());
        assertThat(captor.getValue()).contains("差旅住宿标准是多少").contains("那它呢？");
    }

    @Test
    void normalQueryDoesNotMergePreviousQuestionIntoSupervisorInput() {
        when(messageMapper.selectRecentUserContents(eq(TENANT_ID), eq(900L), anyInt()))
                .thenReturn(List.of("差旅住宿标准是多少"));

        service.send("900", new SendMessageRequest("会议室怎么预约", null, null, null));

        verify(supervisorRouter).route(eq("会议室怎么预约"), anyBoolean(), any());
    }

    @Test
    void contentSafetyBlockPropagatesFromSupervisorWithoutWriting() {
        when(supervisorRouter.route(anyString(), anyBoolean(), any()))
                .thenThrow(new ContentSafetyBlockedException("input blocked by content safety policy"));

        assertThatThrownBy(() -> service.send("900", new SendMessageRequest("能帮我代开发票吗", null, null, null)))
                .isInstanceOfSatisfying(ContentSafetyBlockedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("A0402");
                    assertThat(e.getUserTip()).isEqualTo("内容包含不合规信息，请修改后重试。");
                });
        verify(messageMapper, never()).insertMessage(any());
        verify(taskExecution, never()).createTask(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                any(), any(), any(), any());
    }

    @Test
    void contentSafetyBlockDuringGenerationFailsWithA0402Tip() {
        stubSearchHit();
        when(qwenService.chat(any())).thenThrow(
                new ContentSafetyBlockedException("input blocked by content safety policy"));

        sendAndRun();

        ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
        verify(messageMapper).failMessage(anyLong(), eq(TENANT_ID), errorCaptor.capture(), anyLong());
        assertThat(errorCaptor.getValue()).contains("A0402").contains("内容包含不合规信息，请修改后重试。");
        verify(taskExecution).failTask(anyLong(), eq(TENANT_ID), anyString(), anyString(),
                eq(ContentSafetyBlockedException.USER_TIP), anyBoolean());
        ArgumentCaptor<ConversationAnswerFinishedEvent> eventCaptor =
                ArgumentCaptor.forClass(ConversationAnswerFinishedEvent.class);
        verify(answerEventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().status()).isEqualTo("FAILED");
        assertThat(eventCaptor.getValue().userTip()).isEqualTo(ContentSafetyBlockedException.USER_TIP);
    }

    // ------------------------------------------------------------------ 9.8 重新生成回答

    private ConversationMessage assistantMessage(long id, String status) {
        ConversationMessage m = new ConversationMessage();
        m.setId(id);
        m.setTenantId(TENANT_ID);
        m.setConversationId(900L);
        m.setUserId(200L);
        m.setRole("ASSISTANT");
        m.setStatus(status);
        m.setContent("旧回答");
        m.setTaskId(1001L);
        return m;
    }

    private ConversationMessage userMessage(long id) {
        ConversationMessage m = new ConversationMessage();
        m.setId(id);
        m.setTenantId(TENANT_ID);
        m.setConversationId(900L);
        m.setUserId(200L);
        m.setRole("USER");
        m.setStatus("COMPLETED");
        m.setContent("住宿标准是多少");
        m.setAttachments("[]");
        return m;
    }

    private void stubRegenerateOk() {
        ConversationMessage assistant = assistantMessage(502L, "COMPLETED");
        ConversationMessage user = userMessage(501L);
        when(messageMapper.selectById(502L, TENANT_ID)).thenReturn(assistant);
        when(messageMapper.selectLastMessage(TENANT_ID, 900L)).thenReturn(assistant);
        when(messageMapper.selectPreviousUserMessage(TENANT_ID, 900L, 502L)).thenReturn(user);
        when(messageMapper.resetAssistantForRegenerate(eq(502L), eq(TENANT_ID), anyLong())).thenReturn(1);
        when(messageMapper.selectPreviousUserContent(TENANT_ID, 900L, 501L)).thenReturn("");
    }

    @Test
    void regenerateReusesExistingMessagesAndRunsNewTask() {
        stubRegenerateOk();
        stubSearchHit();

        SendMessageResponse res = service.regenerate("502");

        assertThat(res.userMessageId()).isEqualTo("501");
        assertThat(res.assistantMessageId()).isEqualTo("502");
        assertThat(res.taskId()).isNotBlank();
        assertThat(res.status()).isEqualTo("CREATED");
        verify(messageMapper).resetAssistantForRegenerate(eq(502L), eq(TENANT_ID), anyLong());
        verify(messageMapper).updateTaskId(eq(501L), eq(TENANT_ID), anyLong());
        verify(messageMapper, never()).insertMessage(any());
        verify(conversationMapper).touchAfterRegenerate(eq(900L), eq(TENANT_ID), anyString(), eq("KNOWLEDGE_QA"));
        verify(taskExecution).createTask(anyLong(), eq(TENANT_ID), eq(200L), eq("KNOWLEDGE_QA"), anyString(),
                eq(900L), eq(501L), any(), any());
        assertThat(submitted.get()).isNotNull();
        submitted.get().run();
        verify(messageMapper).completeMessage(eq(502L), eq(TENANT_ID), anyString(), anyString(),
                eq("STOP"), anyLong(), anyString());
    }

    @Test
    void regenerateRejectsMessageStillGenerating() {
        when(messageMapper.selectById(502L, TENANT_ID)).thenReturn(assistantMessage(502L, "GENERATING"));

        assertThatThrownBy(() -> service.regenerate("502"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("A0430");
        verify(messageMapper, never()).resetAssistantForRegenerate(anyLong(), anyLong(), anyLong());
    }

    @Test
    void regenerateRejectsNonLastMessage() {
        when(messageMapper.selectById(502L, TENANT_ID)).thenReturn(assistantMessage(502L, "COMPLETED"));
        when(messageMapper.selectLastMessage(TENANT_ID, 900L)).thenReturn(assistantMessage(602L, "COMPLETED"));

        assertThatThrownBy(() -> service.regenerate("502"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("A0430");
        verify(messageMapper, never()).resetAssistantForRegenerate(anyLong(), anyLong(), anyLong());
    }

    @Test
    void regenerateRejectsMissingMessage() {
        when(messageMapper.selectById(404L, TENANT_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.regenerate("404"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("A0420");
    }

    @Test
    void regenerateRejectsOtherUsersConversation() {
        ConversationMessage assistant = assistantMessage(502L, "COMPLETED");
        assistant.setConversationId(901L);
        when(messageMapper.selectById(502L, TENANT_ID)).thenReturn(assistant);
        when(chatAccess.requireOwned(TENANT_ID, 200L, "901"))
                .thenThrow(BizException.dataForbidden("conversation is not accessible to current user: 901"));

        assertThatThrownBy(() -> service.regenerate("502"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("A0302");
    }

    @Test
    void regenerateConflictWhenConcurrentResetWins() {
        when(messageMapper.selectById(502L, TENANT_ID)).thenReturn(assistantMessage(502L, "COMPLETED"));
        when(messageMapper.selectLastMessage(TENANT_ID, 900L)).thenReturn(assistantMessage(502L, "COMPLETED"));
        when(messageMapper.selectPreviousUserMessage(TENANT_ID, 900L, 502L)).thenReturn(userMessage(501L));
        when(messageMapper.resetAssistantForRegenerate(eq(502L), eq(TENANT_ID), anyLong())).thenReturn(0);

        assertThatThrownBy(() -> service.regenerate("502"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("A0430");
        verify(taskExecution, never()).createTask(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                any(), any(), any(), any());
    }

    @Test
    void failureAfterCompletedDoesNotOverwriteMessage() {
        stubSearchHit();
        when(qwenService.chat(any())).thenReturn(new QwenChatResult(
                "住宿标准每晚不超过 500 元[1]。", "qwen-plus", "stop", QwenChatResult.TokenUsage.ZERO, 10L, false));
        when(messageMapper.selectById(anyLong(), eq(TENANT_ID))).thenReturn(assistantMessage(502L, "COMPLETED"));
        doThrow(new IllegalStateException("task already cancelled")).when(taskExecution)
                .completeTask(anyLong(), anyLong(), anyString(), any());

        sendAndRun();

        verify(messageMapper, never()).failMessage(anyLong(), anyLong(), anyString(), anyLong());
        verify(taskExecution, never()).failTask(anyLong(), anyLong(), anyString(), anyString(), anyString(),
                anyBoolean());
    }
}
