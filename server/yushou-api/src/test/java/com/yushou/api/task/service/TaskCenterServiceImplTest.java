package com.yushou.api.task.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.task.dto.CreateTaskRequest;
import com.yushou.api.task.dto.StatusTransitionRequest;
import com.yushou.api.task.dto.TaskAcceptedResponse;
import com.yushou.api.task.dto.TaskDetailView;
import com.yushou.api.task.dto.TaskEventItem;
import com.yushou.api.task.dto.TaskEventsResponse;
import com.yushou.api.task.dto.TaskStepView;
import com.yushou.api.task.dto.TaskSummaryView;
import com.yushou.api.task.dto.TaskTakeoverRequest;
import com.yushou.api.task.dto.TaskTakeoverResponse;
import com.yushou.api.task.dto.TaskTransitionResponse;
import com.yushou.api.task.service.impl.TaskCenterServiceImpl;
import com.yushou.api.support.RoleBasedDataScope;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.ConversationMapper;
import com.yushou.mapper.ConversationMessageMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.TaskEventMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import com.yushou.model.entity.Conversation;
import com.yushou.model.entity.ConversationMessage;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.FileObject;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.model.entity.Task;
import com.yushou.model.entity.TaskEvent;
import com.yushou.model.entity.TaskStep;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskCenterServiceImplTest {

    private static final String TENANT = "100";
    private static final String USER_ID = "200";
    private static final long TENANT_ID = 100L;
    private static final long USER_ID_L = 200L;
    private static final long TASK_ID = 9001L;
    private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 12, 25, 1, 0, 0, 0, ZoneOffset.UTC);

    private TaskExecutionService taskExecution;
    private TaskRunService taskRunService;
    private TaskMapper taskMapper;
    private TaskStepMapper stepMapper;
    private TaskEventMapper eventMapper;
    private ConfirmationMapper confirmationMapper;
    private KbAccessService kbAccess;
    private DocAccessService docAccess;
    private ConversationMapper conversationMapper;
    private ConversationMessageMapper messageMapper;
    private FileObjectMapper fileObjectMapper;
    private DocumentMapper documentMapper;
    private KnowledgeBaseMapper kbMapper;
    private AuditService audit;
    private ObjectMapper objectMapper;
    private ThreadPoolTaskExecutor sseExecutor;
    private TaskCenterServiceImpl service;
    private UserPrincipal user;

    @BeforeEach
    void setUp() {
        taskExecution = mock(TaskExecutionService.class);
        taskRunService = mock(TaskRunService.class);
        taskMapper = mock(TaskMapper.class);
        stepMapper = mock(TaskStepMapper.class);
        eventMapper = mock(TaskEventMapper.class);
        confirmationMapper = mock(ConfirmationMapper.class);
        kbAccess = mock(KbAccessService.class);
        docAccess = mock(DocAccessService.class);
        conversationMapper = mock(ConversationMapper.class);
        messageMapper = mock(ConversationMessageMapper.class);
        fileObjectMapper = mock(FileObjectMapper.class);
        documentMapper = mock(DocumentMapper.class);
        kbMapper = mock(KnowledgeBaseMapper.class);
        audit = mock(AuditService.class);
        objectMapper = new ObjectMapper();
        sseExecutor = mock(ThreadPoolTaskExecutor.class);
        service = new TaskCenterServiceImpl(taskExecution, taskRunService, taskMapper, stepMapper,
                eventMapper, confirmationMapper, kbAccess, docAccess, conversationMapper, messageMapper,
                fileObjectMapper, documentMapper, kbMapper, audit, new RoleBasedDataScope(), objectMapper,
                sseExecutor);
        withUser(USER_ID, "300", "EMPLOYEE");
    }

    private void withUser(String userId, String deptId, String... roles) {
        user = new UserPrincipal(userId, TENANT, deptId, "林晓彤", "a@example.com", Set.of(roles), Set.of(), 0);
        when(kbAccess.requireUser()).thenReturn(user);
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Task task(String status, Long ownerId) {
        Task t = new Task();
        t.setId(TASK_ID);
        t.setTenantId(TENANT_ID);
        t.setUserId(ownerId);
        t.setScene("KNOWLEDGE_QA");
        t.setTitle("任务标题");
        t.setStatus(status);
        t.setProgress(30);
        t.setCurrentStepCode("MAIN_STEP");
        t.setCreatedAt(T0);
        t.setUpdatedAt(T0);
        return t;
    }

    private Task accessibleTask(String status) {
        return task(status, USER_ID_L);
    }

    private TaskEvent event(long id, String type, String payload) {
        TaskEvent e = new TaskEvent();
        e.setId(id);
        e.setTenantId(TENANT_ID);
        e.setTaskId(TASK_ID);
        e.setEventType(type);
        e.setPayload(payload);
        e.setCreatedAt(T0);
        return e;
    }

    private BizException biz(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String code) {
        BizException ex = org.assertj.core.api.Assertions.catchThrowableOfType(callable, BizException.class);
        assertThat(ex).isNotNull();
        assertThat(ex.getErrorCode()).isEqualTo(code);
        return ex;
    }

    private CreateTaskRequest req(Map<String, Object> input) {
        return new CreateTaskRequest("KNOWLEDGE_QA", null, input, null, null);
    }

    private Map<String, Object> textInput(String text) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("text", text);
        return input;
    }

    // ================================================================== create

    @Test
    void createSuccessWithMinimalText() {
        TaskAcceptedResponse response = service.create(req(textInput("  你好  ")));

        assertThat(response.status()).isEqualTo("CREATED");
        long taskId = Long.parseLong(response.taskId());
        assertThat(taskId).isPositive();
        verify(kbAccess).requirePermission(user, "task:create");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> inputCaptor = ArgumentCaptor.forClass(Map.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> agentsCaptor = ArgumentCaptor.forClass(List.class);
        verify(taskExecution).createTask(eq(taskId), eq(TENANT_ID), eq(USER_ID_L), eq("KNOWLEDGE_QA"),
                eq("知识问答：你好"), isNull(), isNull(), inputCaptor.capture(), agentsCaptor.capture());
        Map<String, Object> normalized = inputCaptor.getValue();
        assertThat(normalized).containsEntry("text", "你好")
                .containsEntry("attachments", List.of())
                .containsEntry("parameters", Map.of());
        assertThat(agentsCaptor.getValue()).containsExactly("SUPERVISOR", "KNOWLEDGE_QA_AGENT");

        verify(audit).record(user, TENANT_ID, USER_ID_L, "TASK_CREATE", "TASK",
                String.valueOf(taskId), "KNOWLEDGE_QA:知识问答：你好", taskId);
        verify(taskRunService).submit(eq(taskId), eq(TENANT_ID), eq(USER_ID_L), eq(user),
                eq("KNOWLEDGE_QA"), anyString());
    }

    @Test
    void createLowercaseSceneWithExplicitTitleAndSceneHint() {
        Map<String, Object> input = textInput("内容");
        input.put("sceneHint", "meeting");
        CreateTaskRequest request = new CreateTaskRequest("meeting_minutes", "  自定义标题  ", input,
                null, null);

        TaskAcceptedResponse response = service.create(request);

        long taskId = Long.parseLong(response.taskId());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> inputCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).createTask(eq(taskId), eq(TENANT_ID), eq(USER_ID_L), eq("MEETING_MINUTES"),
                eq("自定义标题"), isNull(), isNull(), inputCaptor.capture(), any());
        assertThat(inputCaptor.getValue()).containsEntry("sceneHint", "meeting");
        verify(audit).record(user, TENANT_ID, USER_ID_L, "TASK_CREATE", "TASK", String.valueOf(taskId),
                "MEETING_MINUTES:自定义标题", taskId);
    }

    @Test
    void createWithAttachmentValidatesFileAndBuildsTitle() {
        FileObject file = new FileObject();
        file.setId(501L);
        file.setUploaderId(USER_ID_L);
        file.setName("report.pdf");
        file.setMimeType("application/pdf");
        file.setSizeBytes(10L);
        file.setStatus("AVAILABLE");
        when(fileObjectMapper.selectActive(501L, TENANT_ID)).thenReturn(file);

        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("fileId", "501");
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("attachments", List.of(attachment, attachment));

        TaskAcceptedResponse response = service.create(req(input));

        long taskId = Long.parseLong(response.taskId());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> inputCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).createTask(eq(taskId), eq(TENANT_ID), eq(USER_ID_L), eq("KNOWLEDGE_QA"),
                eq("知识问答：附件 report.pdf"), isNull(), isNull(), inputCaptor.capture(), any());
        verify(fileObjectMapper, times(1)).selectActive(501L, TENANT_ID);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> attachments = (List<Map<String, Object>>) inputCaptor.getValue().get("attachments");
        assertThat(attachments).hasSize(1);
        assertThat(attachments.get(0))
                .containsEntry("fileId", "501")
                .containsEntry("name", "report.pdf")
                .containsEntry("mimeType", "application/pdf")
                .containsEntry("sizeBytes", 10L);
    }

    @Test
    void createWithMeetingNumberMeetingIdAndConversationAndMessage() {
        Conversation conversation = new Conversation();
        conversation.setId(7001L);
        conversation.setUserId(USER_ID_L);
        when(conversationMapper.selectActive(7001L, TENANT_ID)).thenReturn(conversation);
        ConversationMessage message = new ConversationMessage();
        message.setId(8001L);
        message.setUserId(USER_ID_L);
        message.setConversationId(7001L);
        when(messageMapper.selectById(8001L, TENANT_ID)).thenReturn(message);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("meetingId", 12345);
        Map<String, Object> input = textInput("会议内容");
        input.put("parameters", params);
        CreateTaskRequest request = new CreateTaskRequest("MEETING_MINUTES", null, input, "7001", "8001");

        TaskAcceptedResponse response = service.create(request);

        long taskId = Long.parseLong(response.taskId());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> inputCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).createTask(eq(taskId), eq(TENANT_ID), eq(USER_ID_L), eq("MEETING_MINUTES"),
                eq("会议纪要：会议内容"), eq(7001L), eq(8001L), inputCaptor.capture(), any());
        @SuppressWarnings("unchecked")
        Map<String, Object> normalizedParams = (Map<String, Object>) inputCaptor.getValue().get("parameters");
        assertThat(normalizedParams).containsEntry("meetingId", "12345");
    }

    @Test
    void createInfersConversationFromSourceMessage() {
        ConversationMessage message = new ConversationMessage();
        message.setId(8001L);
        message.setUserId(USER_ID_L);
        message.setConversationId(7001L);
        when(messageMapper.selectById(8001L, TENANT_ID)).thenReturn(message);

        TaskAcceptedResponse response = service.create(new CreateTaskRequest("KNOWLEDGE_QA", null,
                textInput("hi"), null, "8001"));

        long taskId = Long.parseLong(response.taskId());
        verify(taskExecution).createTask(eq(taskId), eq(TENANT_ID), eq(USER_ID_L), eq("KNOWLEDGE_QA"),
                eq("知识问答：hi"), eq(7001L), eq(8001L), any(), any());
        verify(conversationMapper, never()).selectActive(anyLong(), anyLong());
    }

    @Test
    void createWithDocumentParametersValidatesReadableAndDedupes() {
        Document doc11 = new Document();
        doc11.setId(11L);
        when(documentMapper.selectActive(11L, TENANT_ID)).thenReturn(doc11);
        Document doc12 = new Document();
        doc12.setId(12L);
        when(documentMapper.selectActive(12L, TENANT_ID)).thenReturn(doc12);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", List.of("11", "11", 12));
        Map<String, Object> input = textInput("摘要");
        input.put("parameters", params);

        service.create(new CreateTaskRequest("DOCUMENT_PROCESSING", null, input, null, null));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> inputCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).createTask(anyLong(), eq(TENANT_ID), eq(USER_ID_L), eq("DOCUMENT_PROCESSING"),
                anyString(), isNull(), isNull(), inputCaptor.capture(), any());
        @SuppressWarnings("unchecked")
        Map<String, Object> normalizedParams = (Map<String, Object>) inputCaptor.getValue().get("parameters");
        assertThat(normalizedParams).containsEntry("documentIds", List.of("11", "12"));
        verify(docAccess, times(1)).requireReadable(doc11, user);
        verify(docAccess, times(1)).requireReadable(doc12, user);
    }

    @Test
    void createWithKnowledgeBaseParametersValidatesAccessAndDedupes() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(601L);
        kb.setEnabled(true);
        when(kbAccess.requireKb(TENANT_ID, 601L)).thenReturn(kb);
        when(kbAccess.canRead(kb, user)).thenReturn(true);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("knowledgeBaseIds", List.of("601", "601"));
        Map<String, Object> input = textInput("问题");
        input.put("parameters", params);

        service.create(req(input));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> inputCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).createTask(anyLong(), eq(TENANT_ID), eq(USER_ID_L), eq("KNOWLEDGE_QA"),
                anyString(), isNull(), isNull(), inputCaptor.capture(), any());
        @SuppressWarnings("unchecked")
        Map<String, Object> normalizedParams = (Map<String, Object>) inputCaptor.getValue().get("parameters");
        assertThat(normalizedParams).containsEntry("knowledgeBaseIds", List.of("601"));
        verify(kbAccess, times(1)).requireKb(TENANT_ID, 601L);
        verify(kbAccess, times(1)).canRead(kb, user);
    }

    @Test
    void createScheduleAndCollaborationParametersAreNormalized() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("draftId", " draft-1 ");
        params.put("nullKey", null);
        Map<String, Object> input = textInput("内容");
        input.put("parameters", params);
        service.create(new CreateTaskRequest("SCHEDULE_MANAGEMENT", null, input, null, null));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).createTask(anyLong(), eq(TENANT_ID), eq(USER_ID_L), eq("SCHEDULE_MANAGEMENT"),
                anyString(), isNull(), isNull(), captor.capture(), any());
        @SuppressWarnings("unchecked")
        Map<String, Object> normalized = (Map<String, Object>) captor.getValue().get("parameters");
        assertThat(normalized).containsEntry("draftId", "draft-1");

        Map<String, Object> params2 = new LinkedHashMap<>();
        params2.put("sourceType", "WORK_ITEM");
        params2.put("sourceId", 88);
        Map<String, Object> input2 = textInput("协作");
        input2.put("parameters", params2);
        service.create(new CreateTaskRequest("TASK_COLLABORATION", null, input2, null, null));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor2 = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).createTask(anyLong(), eq(TENANT_ID), eq(USER_ID_L), eq("TASK_COLLABORATION"),
                anyString(), isNull(), isNull(), captor2.capture(), any());
        @SuppressWarnings("unchecked")
        Map<String, Object> normalized2 = (Map<String, Object>) captor2.getValue().get("parameters");
        assertThat(normalized2).containsEntry("sourceType", "WORK_ITEM").containsEntry("sourceId", "88");
    }

    @Test
    void createSkipsNullParameterKeys() {
        Map<Object, Object> rawMap = new LinkedHashMap<>();
        rawMap.put(null, "ignored");
        rawMap.put("meetingId", null);
        Map<String, Object> input = textInput("内容");
        input.put("parameters", rawMap);

        service.create(new CreateTaskRequest("MEETING_MINUTES", null, input, null, null));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).createTask(anyLong(), eq(TENANT_ID), eq(USER_ID_L), eq("MEETING_MINUTES"),
                anyString(), isNull(), isNull(), captor.capture(), any());
        @SuppressWarnings("unchecked")
        Map<String, Object> normalized = (Map<String, Object>) captor.getValue().get("parameters");
        assertThat(normalized).doesNotContainKey("null").containsEntry("meetingId", null);
    }

    @Test
    void createRejectsNullRequestAndInvalidScene() {
        assertThat(biz(() -> service.create(null), "A0401").getMessage()).contains("request body is required");
        assertThat(biz(() -> service.create(new CreateTaskRequest(null, null, textInput("x"), null, null)), "A0401")
                .getMessage()).contains("scene is required");
        assertThat(biz(() -> service.create(new CreateTaskRequest("  ", null, textInput("x"), null, null)), "A0401")
                .getMessage()).contains("scene is required");
        assertThat(biz(() -> service.create(new CreateTaskRequest("UNKNOWN", null, textInput("x"), null, null)), "A0402")
                .getMessage()).contains("invalid scene");
    }

    @Test
    void createRejectsInvalidTitleAndInput() {
        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", "t".repeat(101),
                textInput("x"), null, null)), "A0403").getMessage()).contains("title must be at most 100");
        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, null, null, null)), "A0401")
                .getMessage()).contains("input is required");

        Map<String, Object> nonStringText = new LinkedHashMap<>();
        nonStringText.put("text", 123);
        assertThat(biz(() -> service.create(req(nonStringText)), "A0402").getMessage())
                .contains("input.text must be a string");

        assertThat(biz(() -> service.create(req(textInput("x".repeat(4001)))), "A0403").getMessage())
                .contains("at most 4000 characters");

        assertThat(biz(() -> service.create(req(new LinkedHashMap<>())), "A0401").getMessage())
                .contains("input must contain text or attachments");
        Map<String, Object> blankText = new LinkedHashMap<>();
        blankText.put("text", "   ");
        assertThat(biz(() -> service.create(req(blankText)), "A0401").getMessage())
                .contains("input must contain text or attachments");
    }

    @Test
    void createRejectsInvalidAttachments() {
        Map<String, Object> input = textInput("x");
        input.put("attachments", "not-a-list");
        assertThat(biz(() -> service.create(req(input)), "A0402").getMessage())
                .contains("input.attachments must be an array");

        List<Map<String, Object>> tooMany = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            tooMany.add(Map.of("fileId", String.valueOf(i + 1)));
        }
        Map<String, Object> input2 = textInput("x");
        input2.put("attachments", tooMany);
        assertThat(biz(() -> service.create(req(input2)), "A0403").getMessage())
                .contains("attachments must contain at most 20 items");

        Map<String, Object> input3 = textInput("x");
        input3.put("attachments", List.of("not-a-map"));
        assertThat(biz(() -> service.create(req(input3)), "A0402").getMessage())
                .contains("attachments item must be an object with fileId");

        Map<String, Object> input4 = textInput("x");
        input4.put("attachments", List.of(Map.of("fileId", " ")));
        assertThat(biz(() -> service.create(req(input4)), "A0401").getMessage())
                .contains("attachments.fileId is required");

        Map<String, Object> input5 = textInput("x");
        input5.put("attachments", List.of(Map.of("fileId", "abc")));
        assertThat(biz(() -> service.create(req(input5)), "A0402").getMessage())
                .contains("invalid attachments.fileId");

        Map<String, Object> input6 = textInput("x");
        input6.put("attachments", List.of(Map.of("fileId", "0")));
        assertThat(biz(() -> service.create(req(input6)), "A0402").getMessage())
                .contains("invalid attachments.fileId");
    }

    @Test
    void createRejectsInaccessibleOrUnsupportedAttachment() {
        Map<String, Object> input = textInput("x");
        input.put("attachments", List.of(Map.of("fileId", "501")));

        when(fileObjectMapper.selectActive(501L, TENANT_ID)).thenReturn(null);
        assertThat(biz(() -> service.create(req(input)), "A0302").getMessage())
                .contains("attachment is not accessible");

        FileObject otherUploader = new FileObject();
        otherUploader.setUploaderId(999L);
        when(fileObjectMapper.selectActive(501L, TENANT_ID)).thenReturn(otherUploader);
        assertThat(biz(() -> service.create(req(input)), "A0302").getMessage())
                .contains("attachment is not accessible");

        FileObject nullUploader = new FileObject();
        nullUploader.setUploaderId(null);
        when(fileObjectMapper.selectActive(501L, TENANT_ID)).thenReturn(nullUploader);
        assertThat(biz(() -> service.create(req(input)), "A0302").getMessage())
                .contains("attachment is not accessible");

        FileObject pending = new FileObject();
        pending.setUploaderId(USER_ID_L);
        pending.setStatus("PENDING");
        when(fileObjectMapper.selectActive(501L, TENANT_ID)).thenReturn(pending);
        assertThat(biz(() -> service.create(req(input)), "A0302").getMessage())
                .contains("attachment is not available");

        FileObject exe = new FileObject();
        exe.setUploaderId(USER_ID_L);
        exe.setStatus("AVAILABLE");
        exe.setName("virus.exe");
        when(fileObjectMapper.selectActive(501L, TENANT_ID)).thenReturn(exe);
        assertThat(biz(() -> service.create(req(input)), "A0410").getMessage())
                .contains("unsupported attachment type: exe");

        FileObject noExt = new FileObject();
        noExt.setUploaderId(USER_ID_L);
        noExt.setStatus("AVAILABLE");
        noExt.setName("README");
        when(fileObjectMapper.selectActive(501L, TENANT_ID)).thenReturn(noExt);
        assertThat(biz(() -> service.create(req(input)), "A0410").getMessage())
                .contains("unsupported attachment type: ");

        FileObject dotEnd = new FileObject();
        dotEnd.setUploaderId(USER_ID_L);
        dotEnd.setStatus("AVAILABLE");
        dotEnd.setName("file.");
        when(fileObjectMapper.selectActive(501L, TENANT_ID)).thenReturn(dotEnd);
        assertThat(biz(() -> service.create(req(input)), "A0410").getMessage())
                .contains("unsupported attachment type: ");
    }

    @Test
    void createRejectsInvalidParameters() {
        Map<String, Object> input = textInput("x");
        input.put("parameters", "not-a-map");
        assertThat(biz(() -> service.create(req(input)), "A0402").getMessage())
                .contains("input.parameters must be an object");

        Map<String, Object> docIdsNotList = new LinkedHashMap<>();
        docIdsNotList.put("documentIds", "11");
        Map<String, Object> input2 = textInput("x");
        input2.put("parameters", docIdsNotList);
        assertThat(biz(() -> service.create(new CreateTaskRequest("DOCUMENT_PROCESSING", null, input2, null, null)),
                "A0402").getMessage()).contains("documentIds must be an array");

        List<Object> tooManyDocs = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            tooManyDocs.add(String.valueOf(i + 1));
        }
        Map<String, Object> docParams = new LinkedHashMap<>();
        docParams.put("documentIds", tooManyDocs);
        Map<String, Object> input3 = textInput("x");
        input3.put("parameters", docParams);
        assertThat(biz(() -> service.create(new CreateTaskRequest("DOCUMENT_PROCESSING", null, input3, null, null)),
                "A0403").getMessage()).contains("documentIds must contain at most 20 items");

        Map<String, Object> docParams2 = new LinkedHashMap<>();
        docParams2.put("documentIds", List.of("abc"));
        Map<String, Object> input4 = textInput("x");
        input4.put("parameters", docParams2);
        assertThat(biz(() -> service.create(new CreateTaskRequest("DOCUMENT_PROCESSING", null, input4, null, null)),
                "A0402").getMessage()).contains("invalid parameters.documentIds");

        Map<String, Object> docParams3 = new LinkedHashMap<>();
        docParams3.put("documentIds", List.of("11"));
        Map<String, Object> input5 = textInput("x");
        input5.put("parameters", docParams3);
        when(documentMapper.selectActive(11L, TENANT_ID)).thenReturn(null);
        assertThat(biz(() -> service.create(new CreateTaskRequest("DOCUMENT_PROCESSING", null, input5, null, null)),
                "A0420").getMessage()).contains("document not found: 11");

        Map<String, Object> kbIdsNotList = new LinkedHashMap<>();
        kbIdsNotList.put("knowledgeBaseIds", "601");
        Map<String, Object> input6 = textInput("x");
        input6.put("parameters", kbIdsNotList);
        assertThat(biz(() -> service.create(req(input6)), "A0402").getMessage())
                .contains("knowledgeBaseIds must be an array");

        List<Object> tooManyKbs = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            tooManyKbs.add(String.valueOf(i + 1));
        }
        Map<String, Object> kbParams = new LinkedHashMap<>();
        kbParams.put("knowledgeBaseIds", tooManyKbs);
        Map<String, Object> input7 = textInput("x");
        input7.put("parameters", kbParams);
        assertThat(biz(() -> service.create(req(input7)), "A0403").getMessage())
                .contains("knowledgeBaseIds must contain at most 50 items");

        Map<String, Object> kbParams2 = new LinkedHashMap<>();
        kbParams2.put("knowledgeBaseIds", List.of("0"));
        Map<String, Object> input8 = textInput("x");
        input8.put("parameters", kbParams2);
        assertThat(biz(() -> service.create(req(input8)), "A0402").getMessage())
                .contains("invalid parameters.knowledgeBaseIds");

        Map<String, Object> kbParams3 = new LinkedHashMap<>();
        kbParams3.put("knowledgeBaseIds", List.of("601"));

        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(601L);
        when(kbAccess.requireKb(TENANT_ID, 601L)).thenReturn(kb);
        when(kbAccess.canRead(kb, user)).thenReturn(false);
        Map<String, Object> input9 = textInput("x");
        input9.put("parameters", kbParams3);
        assertThat(biz(() -> service.create(req(input9)), "A0302").getMessage())
                .contains("knowledge base is not visible to current user: 601");
    }

    @Test
    void createRejectsInvalidScalarParameters() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("meetingId", List.of("x"));
        Map<String, Object> input = textInput("x");
        input.put("parameters", params);
        assertThat(biz(() -> service.create(new CreateTaskRequest("MEETING_MINUTES", null, input, null, null)),
                "A0402").getMessage()).contains("parameters.meetingId must be a string or number");

        Map<String, Object> blank = new LinkedHashMap<>();
        blank.put("meetingId", "  ");
        Map<String, Object> input2 = textInput("x");
        input2.put("parameters", blank);
        assertThat(biz(() -> service.create(new CreateTaskRequest("MEETING_MINUTES", null, input2, null, null)),
                "A0401").getMessage()).contains("parameters.meetingId is required");

        Map<String, Object> longValue = new LinkedHashMap<>();
        longValue.put("meetingId", "x".repeat(65));
        Map<String, Object> input3 = textInput("x");
        input3.put("parameters", longValue);
        assertThat(biz(() -> service.create(new CreateTaskRequest("MEETING_MINUTES", null, input3, null, null)),
                "A0403").getMessage()).contains("parameters.meetingId is too long");

        Map<String, Object> longSource = new LinkedHashMap<>();
        longSource.put("sourceId", "x".repeat(129));
        Map<String, Object> input4 = textInput("x");
        input4.put("parameters", longSource);
        assertThat(biz(() -> service.create(new CreateTaskRequest("TASK_COLLABORATION", null, input4, null, null)),
                "A0403").getMessage()).contains("parameters.sourceId is too long");
    }

    @Test
    void createRejectsInvalidConversationAndSourceMessage() {
        Map<String, Object> input = textInput("x");

        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, input, "abc", null)),
                "A0402").getMessage()).contains("invalid conversationId");

        when(conversationMapper.selectActive(7001L, TENANT_ID)).thenReturn(null);
        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, input, "7001", null)),
                "A0420").getMessage()).contains("conversation not found: 7001");

        Conversation other = new Conversation();
        other.setUserId(999L);
        when(conversationMapper.selectActive(7001L, TENANT_ID)).thenReturn(other);
        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, input, "7001", null)),
                "A0302").getMessage()).contains("conversation is not accessible");

        Conversation nullOwner = new Conversation();
        nullOwner.setUserId(null);
        when(conversationMapper.selectActive(7001L, TENANT_ID)).thenReturn(nullOwner);
        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, input, "7001", null)),
                "A0302").getMessage()).contains("conversation is not accessible");

        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, input, null, "abc")),
                "A0402").getMessage()).contains("invalid sourceMessageId");

        when(messageMapper.selectById(8001L, TENANT_ID)).thenReturn(null);
        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, input, null, "8001")),
                "A0420").getMessage()).contains("message not found: 8001");

        ConversationMessage otherMsg = new ConversationMessage();
        otherMsg.setUserId(999L);
        when(messageMapper.selectById(8001L, TENANT_ID)).thenReturn(otherMsg);
        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, input, null, "8001")),
                "A0302").getMessage()).contains("message is not accessible");

        ConversationMessage nullOwnerMsg = new ConversationMessage();
        nullOwnerMsg.setUserId(null);
        when(messageMapper.selectById(8001L, TENANT_ID)).thenReturn(nullOwnerMsg);
        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, input, null, "8001")),
                "A0302").getMessage()).contains("message is not accessible");

        Conversation conversation = new Conversation();
        conversation.setUserId(USER_ID_L);
        when(conversationMapper.selectActive(7001L, TENANT_ID)).thenReturn(conversation);
        ConversationMessage msg = new ConversationMessage();
        msg.setUserId(USER_ID_L);
        msg.setConversationId(7002L);
        when(messageMapper.selectById(8001L, TENANT_ID)).thenReturn(msg);
        assertThat(biz(() -> service.create(new CreateTaskRequest("KNOWLEDGE_QA", null, input, "7001", "8001")),
                "A0402").getMessage()).contains("sourceMessageId does not belong to conversationId");
    }

    // ================================================================== list

    @Test
    void listDefaultMineReturnsSummaries() {
        Task active = task("RUNNING", USER_ID_L);
        active.setCreatedAt(null);
        active.setProgress(null);
        active.setCurrentStepCode(null);
        active.setElapsedMs(null);

        Task done = task("SUCCEEDED", USER_ID_L);
        done.setElapsedMs(500L);

        when(taskMapper.countList(TENANT_ID, "mine", USER_ID_L, null, List.of(), null, null, null, null, null))
                .thenReturn(2L);
        when(taskMapper.selectTaskList(TENANT_ID, "mine", USER_ID_L, null, List.of(), null, null, null, null, null,
                "createdAt", "DESC", 20, 0L)).thenReturn(List.of(active, done));

        PageResult<TaskSummaryView> result = service.list(null, null, null, null, null, null,
                null, null, null, null, null);

        verify(kbAccess).requirePermission(user, "task:read");
        assertThat(result.getTotal()).isEqualTo(2);
        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(20);
        assertThat(result.getList()).hasSize(2);
        TaskSummaryView first = result.getList().get(0);
        assertThat(first.taskId()).isEqualTo("9001");
        assertThat(first.title()).isEqualTo("任务标题");
        assertThat(first.scene()).isEqualTo("KNOWLEDGE_QA");
        assertThat(first.status()).isEqualTo("RUNNING");
        assertThat(first.progress()).isZero();
        assertThat(first.currentStepCode()).isEqualTo("");
        assertThat(first.elapsedMs()).isZero();
        assertThat(first.createdAt()).isEqualTo("");
        assertThat(first.updatedAt()).isEqualTo("2026-12-25 01:00:00");
        assertThat(first.finishedAt()).isEqualTo("");
        TaskSummaryView second = result.getList().get(1);
        assertThat(second.elapsedMs()).isEqualTo(500L);
    }

    @Test
    void listComputesElapsedForActiveTaskWithCreatedAt() {
        Task active = task("RUNNING", USER_ID_L);
        active.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1));
        active.setElapsedMs(5L);

        when(taskMapper.countList(anyLong(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1L);
        when(taskMapper.selectTaskList(anyLong(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), anyInt(), anyLong())).thenReturn(List.of(active));

        PageResult<TaskSummaryView> result = service.list(null, null, null, null, null, null,
                null, null, null, null, null);

        assertThat(result.getList().get(0).elapsedMs()).isGreaterThanOrEqualTo(0L);
    }

    @Test
    void listReturnsEmptyWhenTotalZero() {
        when(taskMapper.countList(anyLong(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0L);

        PageResult<TaskSummaryView> result = service.list(null, null, null, null, null, null,
                2, 10, null, null, null);

        assertThat(result.getTotal()).isZero();
        assertThat(result.getPageNum()).isEqualTo(2);
        assertThat(result.getPageSize()).isEqualTo(10);
        assertThat(result.getList()).isEmpty();
        verify(taskMapper, never()).selectTaskList(anyLong(), any(), anyLong(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), anyInt(), anyLong());
    }

    @Test
    void listClampsPageBeyondLastPage() {
        when(taskMapper.countList(anyLong(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(25L);
        when(taskMapper.selectTaskList(anyLong(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), anyInt(), anyLong())).thenReturn(List.of(task("RUNNING", USER_ID_L)));

        PageResult<TaskSummaryView> result = service.list(null, null, null, null, null, null,
                5, 20, null, null, null);

        verify(taskMapper).selectTaskList(TENANT_ID, "mine", USER_ID_L, null, List.of(), null, null, null, null, null,
                "createdAt", "DESC", 20, 20L);
        assertThat(result.getPageNum()).isEqualTo(2);
        assertThat(result.getPages()).isEqualTo(2);
        assertThat(result.getTotal()).isEqualTo(25);
    }

    @Test
    void listDeptViewAllowedForDeptManagerAndManagerRoles() {
        withUser(USER_ID, "300", "DEPT_MANAGER");
        when(taskMapper.countList(TENANT_ID, "dept", USER_ID_L, 300L, List.of(), null, null, null, null, null))
                .thenReturn(0L);

        service.list(null, null, null, null, null, null, null, null, null, null, "DEPT");

        verify(taskMapper).countList(TENANT_ID, "dept", USER_ID_L, 300L, List.of(), null, null, null, null, null);

        withUser(USER_ID, "300", "PLATFORM_ADMIN");
        service.list(null, null, null, null, null, null, null, null, null, null, "dept");
        verify(taskMapper, times(2)).countList(TENANT_ID, "dept", USER_ID_L, 300L, List.of(), null, null, null, null, null);
    }

    @Test
    void listDeptViewForbiddenWithoutRoleOrDept() {
        withUser(USER_ID, "300", "EMPLOYEE");
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, null, null, null, "dept"),
                "A0301").getMessage()).contains("view=dept is not allowed");

        withUser(USER_ID, "", "DEPT_MANAGER");
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, null, null, null, "dept"),
                "A0301").getMessage()).contains("no department scope");

        withUser(USER_ID, "bad", "DEPT_MANAGER");
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, null, null, null, "dept"),
                "A0301").getMessage()).contains("no department scope");

        withUser(USER_ID, "0", "DEPT_MANAGER");
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, null, null, null, "dept"),
                "A0301").getMessage()).contains("no department scope");
    }

    @Test
    void listAllViewAllowedOnlyForAdminRoles() {
        withUser(USER_ID, "300", "EXECUTIVE");
        when(taskMapper.countList(TENANT_ID, "all", USER_ID_L, null, List.of(), null, null, null, null, null))
                .thenReturn(0L);
        service.list(null, null, null, null, null, null, null, null, null, null, "all");
        verify(taskMapper).countList(TENANT_ID, "all", USER_ID_L, null, List.of(), null, null, null, null, null);

        withUser(USER_ID, "300", "DEPT_MANAGER");
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, null, null, null, "ALL"),
                "A0301").getMessage()).contains("view=all is not allowed");

        withUser(USER_ID, "300", "EMPLOYEE");
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, null, null, null, "all"),
                "A0301").getMessage()).contains("view=all is not allowed");
    }

    @Test
    void listRejectsUnknownView() {
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, null, null, null, "team"),
                "A0402").getMessage()).contains("invalid view: team");
    }

    @Test
    void listNormalizesStatusesAndDedupes() {
        when(taskMapper.countList(TENANT_ID, "mine", USER_ID_L, null, List.of("RUNNING", "PAUSED"),
                null, null, null, null, null)).thenReturn(0L);

        service.list(List.of("running, PAUSED", "RUNNING", "  ", ""), null, null, null, null, null,
                null, null, null, null, null);

        verify(taskMapper).countList(TENANT_ID, "mine", USER_ID_L, null, List.of("RUNNING", "PAUSED"),
                null, null, null, null, null);
    }

    @Test
    void listRejectsInvalidStatus() {
        assertThat(biz(() -> service.list(List.of("DONE"), null, null, null, null, null,
                null, null, null, null, null), "A0402").getMessage()).contains("invalid status: DONE");
    }

    @Test
    void listParsesFiltersAndEscapesKeyword() {
        when(taskMapper.countList(anyLong(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0L);

        service.list(List.of("RUNNING"), " knowledge_qa ", "a%b_c\\d", "7001", "2026-01-01", "2026-01-31",
                null, null, "elapsedMs", "asc", "mine");

        verify(taskMapper).countList(TENANT_ID, "mine", USER_ID_L, null, List.of("RUNNING"), "KNOWLEDGE_QA",
                "a\\%b\\_c\\\\d", 7001L,
                OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC),
                OffsetDateTime.of(2026, 1, 31, 23, 59, 59, 0, ZoneOffset.UTC));
    }

    @Test
    void listParsesDateTimeAndIsoOffsetFilters() {
        when(taskMapper.countList(anyLong(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0L);

        service.list(null, null, null, null, "2026-01-01 08:00:00", "2026-01-02T08:00:00+08:00",
                null, null, null, null, null);

        verify(taskMapper).countList(TENANT_ID, "mine", USER_ID_L, null, List.of(), null, null, null,
                OffsetDateTime.of(2026, 1, 1, 8, 0, 0, 0, ZoneOffset.UTC),
                OffsetDateTime.of(2026, 1, 2, 0, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    void listRejectsInvalidTimeRangeOrFilter() {
        assertThat(biz(() -> service.list(null, null, null, null, "2026-02-01", "2026-01-01", null, null, null, null, null),
                "A0402").getMessage()).contains("createdFrom must be earlier than createdTo");
        assertThat(biz(() -> service.list(null, null, null, null, "bad", null, null, null, null, null, null),
                "A0402").getMessage()).contains("invalid createdFrom");
        assertThat(biz(() -> service.list(null, null, null, null, null, "bad", null, null, null, null, null),
                "A0402").getMessage()).contains("invalid createdTo");
        assertThat(biz(() -> service.list(null, null, null, "abc", null, null, null, null, null, null, null),
                "A0402").getMessage()).contains("invalid conversationId");
    }

    @Test
    void listRejectsInvalidSortAndPaging() {
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, null, "title", null, null),
                "A0402").getMessage()).contains("unsupported sortBy: title");
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, null, null, "sideways", null),
                "A0402").getMessage()).contains("invalid sortOrder: sideways");
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, 0, null, null, null),
                "A0403").getMessage()).contains("pageSize must be between 1 and 100");
        assertThat(biz(() -> service.list(null, null, null, null, null, null, null, 101, null, null, null),
                "A0403").getMessage()).contains("pageSize must be between 1 and 100");
    }

    @Test
    void listDefaultsBlankSortAndNullPage() {
        when(taskMapper.countList(anyLong(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0L);

        PageResult<TaskSummaryView> result = service.list(null, null, null, null, null, null, null, null,
                "  ", "  ", null);

        assertThat(result.getPageNum()).isEqualTo(1);
        assertThat(result.getPageSize()).isEqualTo(20);
        verify(taskMapper).countList(TENANT_ID, "mine", USER_ID_L, null, List.of(), null, null, null, null, null);
    }

    // ================================================================== detail / steps

    @Test
    void detailMapsAllFields() {
        Task t = task("SUCCEEDED", USER_ID_L);
        t.setConversationId(7001L);
        t.setSourceMessageId(8001L);
        t.setInput("{\"text\":\"hi\"}");
        t.setResultSummary("完成");
        t.setOutputRefs("{\"answer\":\"ok\"}");
        t.setError("{\"errorCode\":\"X\"}");
        t.setAgentCodes("[\"SUPERVISOR\",\"AGENT\"]");
        t.setProgress(100);
        t.setCurrentStepCode("MAIN");
        t.setTakenOverFlag(true);
        t.setTakenOverByName("王五");
        t.setTakenOverAt(T0);
        t.setElapsedMs(123L);
        t.setFinishedAt(T0);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(t);

        TaskDetailView view = service.detail("9001");

        assertThat(view.taskId()).isEqualTo("9001");
        assertThat(view.scene()).isEqualTo("KNOWLEDGE_QA");
        assertThat(view.title()).isEqualTo("任务标题");
        assertThat(view.status()).isEqualTo("SUCCEEDED");
        assertThat(view.conversationId()).isEqualTo("7001");
        assertThat(view.sourceMessageId()).isEqualTo("8001");
        assertThat(view.input()).containsEntry("text", "hi");
        assertThat(view.resultSummary()).isEqualTo("完成");
        assertThat(view.outputRefs()).containsEntry("answer", "ok");
        assertThat(view.error()).containsEntry("errorCode", "X");
        assertThat(view.agentCodes()).containsExactly("SUPERVISOR", "AGENT");
        assertThat(view.progress()).isEqualTo(100);
        assertThat(view.currentStepCode()).isEqualTo("MAIN");
        assertThat(view.takenOverFlag()).isTrue();
        assertThat(view.takenOverByName()).isEqualTo("王五");
        assertThat(view.takenOverAt()).isEqualTo("2026-12-25 01:00:00");
        assertThat(view.elapsedMs()).isEqualTo(123L);
        assertThat(view.createdAt()).isEqualTo("2026-12-25 01:00:00");
        assertThat(view.updatedAt()).isEqualTo("2026-12-25 01:00:00");
        assertThat(view.finishedAt()).isEqualTo("2026-12-25 01:00:00");
    }

    @Test
    void detailHandlesNullFieldsAndMalformedJson() {
        Task t = new Task();
        t.setId(TASK_ID);
        t.setTenantId(TENANT_ID);
        t.setUserId(USER_ID_L);
        t.setStatus("RUNNING");
        t.setInput("{bad");
        t.setOutputRefs("not-json");
        t.setError("[]");
        t.setAgentCodes("{bad");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(t);

        TaskDetailView view = service.detail("9001");

        assertThat(view.scene()).isEqualTo("");
        assertThat(view.title()).isEqualTo("");
        assertThat(view.status()).isEqualTo("RUNNING");
        assertThat(view.conversationId()).isEqualTo("");
        assertThat(view.sourceMessageId()).isEqualTo("");
        assertThat(view.input()).isEmpty();
        assertThat(view.resultSummary()).isEqualTo("");
        assertThat(view.outputRefs()).isEmpty();
        assertThat(view.error()).isEmpty();
        assertThat(view.agentCodes()).isEmpty();
        assertThat(view.progress()).isZero();
        assertThat(view.currentStepCode()).isEqualTo("");
        assertThat(view.takenOverFlag()).isFalse();
        assertThat(view.takenOverByName()).isEqualTo("");
        assertThat(view.takenOverAt()).isEqualTo("");
        assertThat(view.elapsedMs()).isZero();
        assertThat(view.createdAt()).isEqualTo("");
        assertThat(view.updatedAt()).isEqualTo("");
        assertThat(view.finishedAt()).isEqualTo("");
    }

    @Test
    void detailParsesJsonNullAndAgentListWithNullItems() {
        Task t = task("SUCCEEDED", USER_ID_L);
        t.setInput("{\"a\":1}");
        t.setAgentCodes("[null,\"A\",1]");
        t.setOutputRefs(null);
        t.setError("null");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(t);

        TaskDetailView view = service.detail("9001");

        assertThat(view.input()).containsEntry("a", 1);
        assertThat(view.agentCodes()).containsExactly("A", "1");
        assertThat(view.outputRefs()).isEmpty();
        assertThat(view.error()).isEmpty();
    }

    @Test
    void detailNotFoundAndInvalidId() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(null);
        assertThat(biz(() -> service.detail("9001"), "A0420").getMessage()).contains("task not found: 9001");

        assertThat(biz(() -> service.detail("abc"), "A0402").getMessage()).contains("invalid taskId");
        assertThat(biz(() -> service.detail("0"), "A0402").getMessage()).contains("invalid taskId");
        assertThat(biz(() -> service.detail(" "), "A0401").getMessage()).contains("taskId is required");
    }

    @Test
    void detailDeniedForNonOwnerEmployeeRecordsOutcome() {
        Task other = task("RUNNING", 999L);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(other);

        assertThat(biz(() -> service.detail("9001"), "A0302").getMessage()).contains("not accessible");

        verify(audit).recordOutcome(user, TENANT_ID, USER_ID_L, "TASK_ACCESS_DENIED", "TASK", "9001", "9001",
                false, "A0302", "no data permission for task", TASK_ID, null, null);
    }

    @Test
    void detailAllowsAdminRole() {
        withUser(USER_ID, "300", "PLATFORM_ADMIN");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", 999L));

        TaskDetailView view = service.detail("9001");

        assertThat(view.taskId()).isEqualTo("9001");
        verify(audit, never()).recordOutcome(any(), anyLong(), anyLong(), anyString(), anyString(), anyString(),
                anyString(), org.mockito.ArgumentMatchers.anyBoolean(), anyString(), anyString(), anyLong(),
                any(), any());
    }

    @Test
    void detailAllowsDeptManagerWhenSameDepartment() {
        withUser(USER_ID, "300", "DEPT_MANAGER");
        Task other = task("RUNNING", 999L);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(other);
        when(taskMapper.selectUserDept(TENANT_ID, 999L)).thenReturn(300L);

        assertThat(service.detail("9001").taskId()).isEqualTo("9001");
        verify(taskMapper).selectUserDept(TENANT_ID, 999L);

        when(taskMapper.selectUserDept(TENANT_ID, 999L)).thenReturn(400L);
        assertThat(biz(() -> service.detail("9001"), "A0302").getMessage()).contains("not accessible");

        when(taskMapper.selectUserDept(TENANT_ID, 999L)).thenReturn(null);
        assertThat(biz(() -> service.detail("9001"), "A0302").getMessage()).contains("not accessible");
    }

    @Test
    void detailDeptManagerWithInvalidOrNullOwnerDepartmentDenied() {
        withUser(USER_ID, "bad-dept", "DEPT_MANAGER");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", 999L));
        assertThat(biz(() -> service.detail("9001"), "A0302").getMessage()).contains("not accessible");

        withUser(USER_ID, "300", "DEPT_MANAGER");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", null));
        assertThat(biz(() -> service.detail("9001"), "A0302").getMessage()).contains("not accessible");
    }

    @Test
    void stepsMapsFieldsAndHandlesMalformedToolNames() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));

        TaskStep s1 = new TaskStep();
        s1.setId(501L);
        s1.setTaskId(TASK_ID);
        s1.setStepCode("PLAN_TASK");
        s1.setStepName("解析任务");
        s1.setSeq(2);
        s1.setStatus("SUCCEEDED");
        s1.setAgentCode("SUPERVISOR");
        s1.setConfirmationId(77L);
        s1.setToolNames("[\"toolA\",null,\"toolB\"]");
        s1.setInputSummary("输入摘要");
        s1.setOutputSummary("输出摘要");
        s1.setErrorCode("");
        s1.setErrorMessage("");
        s1.setStartedAt(T0);
        s1.setFinishedAt(T0.plusSeconds(2));
        s1.setElapsedMs(2000L);

        TaskStep s2 = new TaskStep();
        s2.setId(502L);
        s2.setTaskId(TASK_ID);
        s2.setToolNames("{bad");
        s2.setElapsedMs(null);

        when(stepMapper.selectByTask(TASK_ID, TENANT_ID)).thenReturn(List.of(s1, s2));

        List<TaskStepView> steps = service.steps("9001");

        assertThat(steps).hasSize(2);
        TaskStepView first = steps.get(0);
        assertThat(first.stepId()).isEqualTo("501");
        assertThat(first.taskId()).isEqualTo("9001");
        assertThat(first.stepCode()).isEqualTo("PLAN_TASK");
        assertThat(first.stepName()).isEqualTo("解析任务");
        assertThat(first.seq()).isEqualTo(2);
        assertThat(first.status()).isEqualTo("SUCCEEDED");
        assertThat(first.agentCode()).isEqualTo("SUPERVISOR");
        assertThat(first.confirmationId()).isEqualTo("77");
        assertThat(first.toolNames()).containsExactly("toolA", "toolB");
        assertThat(first.inputSummary()).isEqualTo("输入摘要");
        assertThat(first.outputSummary()).isEqualTo("输出摘要");
        assertThat(first.errorCode()).isEqualTo("");
        assertThat(first.errorMessage()).isEqualTo("");
        assertThat(first.startedAt()).isEqualTo("2026-12-25 01:00:00");
        assertThat(first.finishedAt()).isEqualTo("2026-12-25 01:00:02");
        assertThat(first.elapsedMs()).isEqualTo(2000L);

        TaskStepView second = steps.get(1);
        assertThat(second.stepCode()).isEqualTo("");
        assertThat(second.stepName()).isEqualTo("");
        assertThat(second.seq()).isZero();
        assertThat(second.status()).isEqualTo("");
        assertThat(second.agentCode()).isEqualTo("");
        assertThat(second.confirmationId()).isEqualTo("");
        assertThat(second.toolNames()).isEmpty();
        assertThat(second.startedAt()).isEqualTo("");
        assertThat(second.finishedAt()).isEqualTo("");
        assertThat(second.elapsedMs()).isZero();
    }

    @Test
    void stepsRejectsInaccessibleTask() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", 999L));

        assertThat(biz(() -> service.steps("9001"), "A0302").getMessage()).contains("not accessible");
        verify(stepMapper, never()).selectByTask(anyLong(), anyLong());
    }

    // ================================================================== events

    @Test
    void eventsSuccessWithAfterSeqAndLimitFiltersDelta() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));
        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, 5L, 10)).thenReturn(List.of(
                event(6L, "message.delta", "{}"),
                event(7L, "task.status", "{\"status\":\"RUNNING\",\"previousStatus\":\"PLANNING\"}")
        ));

        TaskEventsResponse response = service.events("9001", " 5 ", 10);

        assertThat(response.nextSeq()).isEqualTo("7");
        assertThat(response.events()).hasSize(1);
        TaskEventItem item = response.events().get(0);
        assertThat(item.eventSeq()).isEqualTo("7");
        assertThat(item.eventType()).isEqualTo("TASK_STATUS");
        assertThat(item.title()).isEqualTo("任务状态：RUNNING");
        assertThat(item.detailSummary()).isEqualTo("PLANNING → RUNNING");
        assertThat(item.status()).isEqualTo("RUNNING");
        assertThat(item.occurredAt()).isEqualTo("2026-12-25 01:00:00");
    }

    @Test
    void eventsDefaultsLimitAndAfterSeq() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));
        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, null, 50)).thenReturn(List.of());

        TaskEventsResponse response = service.events("9001", null, null);

        assertThat(response.events()).isEmpty();
        assertThat(response.nextSeq()).isEqualTo("0");

        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, 9L, 50)).thenReturn(List.of());
        assertThat(service.events("9001", "9", null).nextSeq()).isEqualTo("9");
    }

    @Test
    void eventsRejectsInvalidLimitAndAfterSeq() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));

        assertThat(biz(() -> service.events("9001", null, 0), "A0403").getMessage())
                .contains("limit must be between 1 and 200");
        assertThat(biz(() -> service.events("9001", null, 201), "A0403").getMessage())
                .contains("limit must be between 1 and 200");
        assertThat(biz(() -> service.events("9001", "abc", null), "A0402").getMessage())
                .contains("invalid afterSeq");
        assertThat(biz(() -> service.events("9001", "-1", null), "A0402").getMessage())
                .contains("invalid afterSeq");
    }

    @Test
    void eventsMapsAllTimelineEventTypes() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));
        List<TaskEvent> rows = List.of(
                event(1L, "task.status", "{}"),
                event(2L, "step.status", "{\"status\":\"SUCCEEDED\",\"stepCode\":\"PLAN_TASK\","
                        + "\"agentCode\":\"SUPERVISOR\",\"elapsedMs\":120}"),
                event(3L, "step.status", "{\"status\":\"FAILED\",\"stepCode\":\"S1\",\"elapsedMs\":\"50\"}"),
                event(4L, "step.status", "{\"status\":\"RUNNING\",\"stepCode\":\"S2\",\"elapsedMs\":\"x\"}"),
                event(5L, "step.status", "{\"status\":\"SKIPPED\"}"),
                event(6L, "step.status", "{\"status\":\"CANCELLED\"}"),
                event(7L, "step.status", "{\"status\":\"WAITING_CONFIRM\"}"),
                event(8L, "step.status", "{\"status\":\"OTHER\"}"),
                event(9L, "task.completed", "{\"elapsedMs\":\"300\"}"),
                event(10L, "task.failed", "{\"userTip\":\"稍后重试\",\"errorMessage\":\"err\"}"),
                event(11L, "task.failed", "{\"errorMessage\":\"" + "e".repeat(300) + "\"}"),
                event(12L, "confirmation.required", "{\"title\":\"发送\",\"confirmationType\":\"SEND\","
                        + "\"expiresAt\":\"2026-12-25 10:00:00\"}"),
                event(13L, "message.completed", "{\"content\":\"你好\"}"),
                event(14L, "custom.event", "bad-json"),
                event(15L, "step.status", "{}")
        );
        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, null, 50)).thenReturn(rows);

        TaskEventsResponse response = service.events("9001", null, null);

        List<TaskEventItem> items = response.events();
        assertThat(items).hasSize(15);
        assertThat(response.nextSeq()).isEqualTo("15");

        assertThat(items.get(0).title()).isEqualTo("任务状态：");
        assertThat(items.get(0).detailSummary()).isEqualTo("");
        assertThat(items.get(0).status()).isEqualTo("");

        assertThat(items.get(1).title()).isEqualTo("步骤「PLAN_TASK」已完成");
        assertThat(items.get(1).detailSummary()).isEqualTo("执行器 SUPERVISOR，耗时 120 ms");
        assertThat(items.get(1).status()).isEqualTo("SUCCEEDED");
        assertThat(items.get(2).title()).isEqualTo("步骤「S1」失败");
        assertThat(items.get(2).detailSummary()).isEqualTo("执行器 ，耗时 50 ms");
        assertThat(items.get(3).title()).isEqualTo("步骤「S2」执行中");
        assertThat(items.get(3).detailSummary()).isEqualTo("执行器 ，耗时 0 ms");
        assertThat(items.get(4).title()).isEqualTo("步骤「」已跳过");
        assertThat(items.get(5).title()).isEqualTo("步骤「」已取消");
        assertThat(items.get(6).title()).isEqualTo("步骤「」等待确认");
        assertThat(items.get(7).title()).isEqualTo("步骤「」待执行");

        assertThat(items.get(8).title()).isEqualTo("任务已完成");
        assertThat(items.get(8).detailSummary()).isEqualTo("耗时 300 ms");
        assertThat(items.get(8).status()).isEqualTo("SUCCEEDED");

        assertThat(items.get(9).title()).isEqualTo("任务失败");
        assertThat(items.get(9).detailSummary()).isEqualTo("稍后重试");
        assertThat(items.get(9).status()).isEqualTo("FAILED");
        assertThat(items.get(10).detailSummary()).hasSize(200);

        assertThat(items.get(11).title()).isEqualTo("需要确认：发送");
        assertThat(items.get(11).detailSummary()).isEqualTo("类型 SEND，过期时间 2026-12-25 10:00:00");
        assertThat(items.get(11).status()).isEqualTo("WAITING_CONFIRM");

        assertThat(items.get(12).title()).isEqualTo("消息生成完成");
        assertThat(items.get(12).detailSummary()).isEqualTo("共 2 字");
        assertThat(items.get(12).status()).isEqualTo("COMPLETED");

        assertThat(items.get(13).eventType()).isEqualTo("CUSTOM_EVENT");
        assertThat(items.get(13).title()).isEqualTo("CUSTOM_EVENT");
        assertThat(items.get(13).detailSummary()).isEqualTo("");
        assertThat(items.get(13).status()).isEqualTo("");

        assertThat(items.get(14).title()).isEqualTo("步骤「」待执行");
    }

    @Test
    void eventsWithNullPayloadAndNullEventType() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));
        TaskEvent nullPayload = event(1L, "task.status", null);
        TaskEvent nullType = event(2L, null, "{}");
        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, null, 50)).thenReturn(List.of(nullPayload, nullType));

        TaskEventsResponse response = service.events("9001", null, null);

        assertThat(response.events().get(0).title()).isEqualTo("任务状态：");
        assertThat(response.events().get(1).eventType()).isEqualTo("");
    }

    // ================================================================== stream

    @Test
    void streamSendsEventsThenTailAndCompletes() {
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(sseExecutor).execute(any(Runnable.class));
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("SUCCEEDED"));
        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, 0L, 200)).thenReturn(List.of(
                event(10L, "task.status", null),
                event(11L, "task.completed", "{\"elapsedMs\":1}")
        ));
        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, 11L, 200)).thenReturn(List.of(
                event(12L, "task.status", "{}")
        ));

        SseEmitter emitter = service.stream("9001", null);

        assertThat(emitter).isNotNull();
        verify(eventMapper).selectAfter(TASK_ID, TENANT_ID, 0L, 200);
        verify(eventMapper).selectAfter(TASK_ID, TENANT_ID, 11L, 200);
        verify(sseExecutor).execute(any(Runnable.class));
    }

    @Test
    void streamRespectsLastEventIdAndClosesWhenTerminal() {
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(sseExecutor).execute(any(Runnable.class));
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("FAILED"));
        when(eventMapper.selectAfter(anyLong(), anyLong(), any(), anyInt())).thenReturn(List.of());

        assertThat(service.stream("9001", " 5 ")).isNotNull();

        verify(eventMapper, times(2)).selectAfter(TASK_ID, TENANT_ID, 5L, 200);
    }

    @Test
    void streamContinuesWhenBatchFull() {
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(sseExecutor).execute(any(Runnable.class));
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("SUCCEEDED"));
        List<TaskEvent> batch = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            batch.add(event(i, "task.status", "{}"));
        }
        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, 0L, 200)).thenReturn(batch);
        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, 200L, 200)).thenReturn(List.of(
                event(201L, "task.status", "{}")));
        when(eventMapper.selectAfter(TASK_ID, TENANT_ID, 201L, 200)).thenReturn(List.of());

        assertThat(service.stream("9001", "0")).isNotNull();

        verify(eventMapper).selectAfter(TASK_ID, TENANT_ID, 0L, 200);
        verify(eventMapper).selectAfter(TASK_ID, TENANT_ID, 200L, 200);
        verify(eventMapper).selectAfter(TASK_ID, TENANT_ID, 201L, 200);
    }

    @Test
    void streamRejectsInvalidLastEventId() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));

        assertThat(biz(() -> service.stream("9001", "abc"), "A0402").getMessage())
                .contains("invalid Last-Event-ID: abc");
        assertThat(biz(() -> service.stream("9001", "-1"), "A0402").getMessage())
                .contains("invalid Last-Event-ID: -1");
    }

    @Test
    void streamHandlesExecutorRejection() {
        doThrow(new RuntimeException("pool closed")).when(sseExecutor).execute(any(Runnable.class));
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));

        assertThatCode(() -> assertThat(service.stream("9001", null)).isNotNull()).doesNotThrowAnyException();
        verify(sseExecutor).execute(any(Runnable.class));
    }

    @Test
    void streamFailsWhenTaskNotFound() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(null);

        assertThat(biz(() -> service.stream("9001", null), "A0420").getMessage()).contains("task not found");
        verify(sseExecutor, never()).execute(any(Runnable.class));
    }

    // ================================================================== transition

    @Test
    void transitionNotFoundAndInvalidRequest() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(null);
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("PAUSED", null)),
                "A0420").getMessage()).contains("task not found: 9001");

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));
        assertThat(biz(() -> service.transition("9001", null), "A0401").getMessage())
                .contains("targetStatus is required");
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("  ", null)), "A0401")
                .getMessage()).contains("targetStatus is required");
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("DONE", null)), "A0402")
                .getMessage()).contains("invalid targetStatus: DONE");
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("PAUSED", "r".repeat(201))),
                "A0403").getMessage()).contains("reason must be at most 200 characters");
    }

    @Test
    void transitionPauseFromRunningSucceeds() {
        Task before = accessibleTask("RUNNING");
        before.setProgress(60);
        before.setCurrentStepCode("STEP_X");
        Task saved = accessibleTask("PAUSED");
        saved.setUpdatedAt(T0);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, saved);

        TaskTransitionResponse response = service.transition("9001", new StatusTransitionRequest("paused", null));

        verify(taskExecution).transitionTo(TASK_ID, TENANT_ID, "PAUSED", 60, "STEP_X");
        verify(taskMapper, never()).resetForRetry(anyLong(), anyLong());
        verify(stepMapper, never()).cancelOpenSteps(anyLong(), anyLong());
        verify(confirmationMapper, never()).cancelPendingByTask(anyLong(), anyLong());
        verify(audit).record(user, TENANT_ID, USER_ID_L, "TASK_STATUS_TRANSITION", "TASK", "9001",
                "RUNNING->PAUSED", TASK_ID);
        assertThat(response.taskId()).isEqualTo("9001");
        assertThat(response.status()).isEqualTo("PAUSED");
        assertThat(response.updatedAt()).isEqualTo("2026-12-25 01:00:00");
    }

    @Test
    void transitionPauseHandlesNullProgressAndStepCode() {
        Task before = accessibleTask("RUNNING");
        before.setProgress(null);
        before.setCurrentStepCode(null);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, accessibleTask("PAUSED"));

        service.transition("9001", new StatusTransitionRequest("PAUSED", "  休息  "));

        verify(taskExecution).transitionTo(TASK_ID, TENANT_ID, "PAUSED", 0, "");
        verify(audit).record(user, TENANT_ID, USER_ID_L, "TASK_STATUS_TRANSITION", "TASK", "9001",
                "RUNNING->PAUSED:休息", TASK_ID);
    }

    @Test
    void transitionResumeSubmitsOnlyWhenNotActive() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("PAUSED"),
                accessibleTask("RUNNING"));
        when(taskRunService.isActive(TASK_ID)).thenReturn(true);

        TaskTransitionResponse response = service.transition("9001", new StatusTransitionRequest("RUNNING", null));

        verify(taskExecution).transitionTo(TASK_ID, TENANT_ID, "RUNNING", 30, "MAIN_STEP");
        verify(taskRunService, never()).submit(anyLong(), anyLong(), anyLong(), any(), anyString(), anyString());
        assertThat(response.status()).isEqualTo("RUNNING");

        when(taskRunService.isActive(TASK_ID)).thenReturn(false);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("PAUSED"),
                accessibleTask("RUNNING"));
        service.transition("9001", new StatusTransitionRequest("running", null));
        verify(taskRunService).submit(eq(TASK_ID), eq(TENANT_ID), eq(USER_ID_L), eq(user),
                eq("KNOWLEDGE_QA"), anyString());
    }

    @Test
    void transitionCancelByOwnerCancelsOpenStepsAndConfirmations() {
        Task before = accessibleTask("RUNNING");
        before.setProgress(null);
        Task saved = accessibleTask("CANCELLED");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, saved);

        TaskTransitionResponse response = service.transition("9001", new StatusTransitionRequest("CANCELLED", ""));

        verify(taskExecution).transitionTo(TASK_ID, TENANT_ID, "CANCELLED", 0, "MAIN_STEP");
        verify(stepMapper).cancelOpenSteps(TASK_ID, TENANT_ID);
        verify(confirmationMapper).cancelPendingByTask(TENANT_ID, TASK_ID);
        verify(audit).record(user, TENANT_ID, USER_ID_L, "TASK_STATUS_TRANSITION", "TASK", "9001",
                "RUNNING->CANCELLED", TASK_ID);
        assertThat(response.status()).isEqualTo("CANCELLED");
    }

    @Test
    void transitionRetryFromFailedResetsAndResubmits() {
        Task before = accessibleTask("FAILED");
        Task saved = accessibleTask("PLANNING");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, saved);

        TaskTransitionResponse response = service.transition("9001", new StatusTransitionRequest("PLANNING", "重试"));

        verify(taskMapper).resetForRetry(TASK_ID, TENANT_ID);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> eventCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).appendEvent(eq(TENANT_ID), eq(TASK_ID), eq("task.status"), eventCaptor.capture());
        assertThat(eventCaptor.getValue())
                .containsEntry("taskId", "9001")
                .containsEntry("status", "PLANNING")
                .containsEntry("previousStatus", "FAILED");
        assertThat(String.valueOf(eventCaptor.getValue().get("occurredAt"))).isNotBlank();
        verify(taskRunService).submit(eq(TASK_ID), eq(TENANT_ID), eq(USER_ID_L), eq(user),
                eq("KNOWLEDGE_QA"), anyString());
        verify(taskExecution, never()).transitionTo(anyLong(), anyLong(), anyString(), anyInt(), anyString());
        assertThat(response.status()).isEqualTo("PLANNING");
        verify(audit).record(user, TENANT_ID, USER_ID_L, "TASK_STATUS_TRANSITION", "TASK", "9001",
                "FAILED->PLANNING:重试", TASK_ID);
    }

    @Test
    void transitionNonOwnerEmployeeDeniedAndRecorded() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", 999L));

        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("PAUSED", null)),
                "A0302").getMessage()).contains("not accessible");

        verify(audit).recordOutcome(user, TENANT_ID, USER_ID_L, "TASK_STATUS_TRANSITION", "TASK", "9001", "9001",
                false, "A0302", "no permission to change task status", TASK_ID, null, null);
    }

    @Test
    void transitionNonOwnerManagerAllowedWithTaskManagePermission() {
        withUser(USER_ID, "300", "EXECUTIVE");
        when(kbAccess.hasPermission(any(), eq("task:manage"))).thenReturn(true);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", 999L), task("PAUSED", 999L));

        TaskTransitionResponse response = service.transition("9001", new StatusTransitionRequest("PAUSED", null));
        assertThat(response.status()).isEqualTo("PAUSED");
        verify(taskExecution).transitionTo(TASK_ID, TENANT_ID, "PAUSED", 30, "MAIN_STEP");

        // 无 task:manage 权限的非发起人仍被拒绝（即便是管理者角色）
        withUser(USER_ID, "300", "EXECUTIVE");
        when(kbAccess.hasPermission(any(), eq("task:manage"))).thenReturn(false);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", 999L));
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("CANCELLED", null)), "A0302")
                .getMessage()).contains("not accessible");
    }

    @Test
    void transitionBlockedWhenTakenOverExceptCancel() {
        Task before = accessibleTask("RUNNING");
        before.setTakenOverFlag(true);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before);

        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("PAUSED", null)), "A0430")
                .getMessage()).contains("task has been taken over and can only be cancelled");

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, accessibleTask("CANCELLED"));
        TaskTransitionResponse response = service.transition("9001", new StatusTransitionRequest("CANCELLED", null));
        assertThat(response.status()).isEqualTo("CANCELLED");
        verify(stepMapper).cancelOpenSteps(TASK_ID, TENANT_ID);
    }

    @Test
    void transitionRejectsDisallowedStatusChanges() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("PAUSED"));
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("PAUSED", null)), "A0430")
                .getMessage()).contains("task status transition not allowed: PAUSED -> PAUSED");

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("PAUSED"));
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("PLANNING", null)), "A0430")
                .getMessage()).contains("PAUSED -> PLANNING");

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("RUNNING", null)), "A0430")
                .getMessage()).contains("RUNNING -> RUNNING");

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("SUCCEEDED"));
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("CANCELLED", null)), "A0430")
                .getMessage()).contains("SUCCEEDED -> CANCELLED");

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("CANCELLED"));
        assertThat(biz(() -> service.transition("9001", new StatusTransitionRequest("CANCELLED", null)), "A0430")
                .getMessage()).contains("CANCELLED -> CANCELLED");
    }

    @Test
    void transitionFallsBackWhenSavedTaskMissing() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"), null);

        TaskTransitionResponse response = service.transition("9001", new StatusTransitionRequest("PAUSED", null));

        assertThat(response.taskId()).isEqualTo("9001");
        assertThat(response.status()).isEqualTo("PAUSED");
        assertThat(response.updatedAt()).isNotBlank();
    }

    @Test
    void transitionInvalidTaskId() {
        assertThat(biz(() -> service.transition("abc", new StatusTransitionRequest("PAUSED", null)), "A0402")
                .getMessage()).contains("invalid taskId");
    }

    // ================================================================== takeover

    @Test
    void takeoverSuccessMarksTakenOverAndRecordsAudit() {
        Task before = accessibleTask("RUNNING");
        Task saved = accessibleTask("PAUSED");
        saved.setTakenOverFlag(true);
        saved.setTakenOverByName("林晓彤");
        saved.setTakenOverAt(T0);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, saved);
        when(kbAccess.resolveUserName(TENANT_ID, USER_ID_L)).thenReturn("林晓彤");

        TaskTakeoverResponse response = service.takeover("9001", new TaskTakeoverRequest("人工接管"));

        verify(taskMapper).updateTakeover(TASK_ID, TENANT_ID, USER_ID_L, "林晓彤");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> eventCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).appendEvent(eq(TENANT_ID), eq(TASK_ID), eq("task.status"), eventCaptor.capture());
        assertThat(eventCaptor.getValue())
                .containsEntry("taskId", "9001")
                .containsEntry("status", "PAUSED")
                .containsEntry("previousStatus", "RUNNING");
        verify(audit).record(user, TENANT_ID, USER_ID_L, "TASK_TAKEOVER", "TASK", "9001", "人工接管", TASK_ID);
        assertThat(response.taskId()).isEqualTo("9001");
        assertThat(response.status()).isEqualTo("PAUSED");
        assertThat(response.takenOverFlag()).isTrue();
        assertThat(response.takenOverByName()).isEqualTo("林晓彤");
        assertThat(response.takenOverAt()).isEqualTo("2026-12-25 01:00:00");
    }

    @Test
    void takeoverAlreadyTakenOverWhilePausedReturnsExistingWithoutWriting() {
        Task before = accessibleTask("PAUSED");
        before.setTakenOverFlag(true);
        before.setTakenOverByName("张三");
        before.setTakenOverAt(T0);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before);

        TaskTakeoverResponse response = service.takeover("9001", new TaskTakeoverRequest("再次接管"));

        verify(taskMapper, never()).updateTakeover(anyLong(), anyLong(), anyLong(), anyString());
        verify(taskExecution, never()).appendEvent(anyLong(), anyLong(), anyString(), any());
        verify(audit, never()).record(any(), anyLong(), anyLong(), anyString(), anyString(), anyString(), anyString(), any());
        assertThat(response.takenOverFlag()).isTrue();
        assertThat(response.takenOverByName()).isEqualTo("张三");
        assertThat(response.takenOverAt()).isEqualTo("2026-12-25 01:00:00");
    }

    @Test
    void takeoverAllowedForWaitingConfirmAndPaused() {
        Task before = accessibleTask("WAITING_CONFIRM");
        Task saved = accessibleTask("PAUSED");
        saved.setTakenOverByName("张三");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, saved);

        TaskTakeoverResponse response = service.takeover("9001", new TaskTakeoverRequest(null));

        verify(audit).record(user, TENANT_ID, USER_ID_L, "TASK_TAKEOVER", "TASK", "9001", "takeover", TASK_ID);
        assertThat(response.takenOverByName()).isEqualTo("张三");
        assertThat(response.takenOverAt()).isEqualTo("");
    }

    @Test
    void takeoverPausedWithoutTakenOverFlagProceeds() {
        Task before = accessibleTask("PAUSED");
        before.setTakenOverFlag(false);
        Task saved = accessibleTask("PAUSED");
        saved.setTakenOverByName("林晓彤");
        saved.setTakenOverAt(T0);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, saved);
        when(kbAccess.resolveUserName(TENANT_ID, USER_ID_L)).thenReturn("林晓彤");

        TaskTakeoverResponse response = service.takeover("9001", null);

        verify(taskMapper).updateTakeover(TASK_ID, TENANT_ID, USER_ID_L, "林晓彤");
        assertThat(response.takenOverByName()).isEqualTo("林晓彤");
    }

    @Test
    void takeoverResolveUserNameBlankFallsBackToUserId() {
        Task before = accessibleTask("RUNNING");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, null);
        when(kbAccess.resolveUserName(TENANT_ID, USER_ID_L)).thenReturn("   ");

        TaskTakeoverResponse response = service.takeover("9001", new TaskTakeoverRequest("接管"));

        verify(taskMapper).updateTakeover(TASK_ID, TENANT_ID, USER_ID_L, "200");
        assertThat(response.takenOverByName()).isEqualTo("200");
        assertThat(response.takenOverAt()).isNotBlank();
    }

    @Test
    void takeoverSavedTaskNameNullBecomesEmpty() {
        Task before = accessibleTask("RUNNING");
        Task saved = accessibleTask("PAUSED");
        saved.setTakenOverByName(null);
        saved.setTakenOverAt(null);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before, saved);
        when(kbAccess.resolveUserName(TENANT_ID, USER_ID_L)).thenReturn("林晓彤");

        TaskTakeoverResponse response = service.takeover("9001", new TaskTakeoverRequest("接管"));

        assertThat(response.takenOverByName()).isEqualTo("");
        assertThat(response.takenOverAt()).isEqualTo("");
    }

    @Test
    void takeoverNotFoundAndNotOwner() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(null);
        assertThat(biz(() -> service.takeover("9001", new TaskTakeoverRequest("x")), "A0420").getMessage())
                .contains("task not found: 9001");

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", 999L));
        assertThat(biz(() -> service.takeover("9001", new TaskTakeoverRequest("x")), "A0302").getMessage())
                .contains("not accessible");
        verify(audit).recordOutcome(user, TENANT_ID, USER_ID_L, "TASK_TAKEOVER", "TASK", "9001", "9001",
                false, "A0302", "no permission to take over task", TASK_ID, null, null);

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", null));
        assertThat(biz(() -> service.takeover("9001", new TaskTakeoverRequest("x")), "A0302").getMessage())
                .contains("not accessible");
    }

    @Test
    void takeoverAllowedForNonOwnerWithTaskManagePermission() {
        withUser(USER_ID, "300", "EXECUTIVE");
        when(kbAccess.hasPermission(any(), eq("task:manage"))).thenReturn(true);
        Task saved = task("PAUSED", 999L);
        saved.setTakenOverFlag(true);
        saved.setTakenOverByName("林晓彤");
        saved.setTakenOverAt(T0);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("RUNNING", 999L), saved);
        when(kbAccess.resolveUserName(TENANT_ID, USER_ID_L)).thenReturn("林晓彤");

        TaskTakeoverResponse response = service.takeover("9001", new TaskTakeoverRequest("管理员接管"));

        assertThat(response.status()).isEqualTo("PAUSED");
        verify(taskMapper).updateTakeover(TASK_ID, TENANT_ID, USER_ID_L, "林晓彤");
        verify(audit).record(user, TENANT_ID, USER_ID_L, "TASK_TAKEOVER", "TASK", "9001", "管理员接管", TASK_ID);
    }

    @Test
    void takeoverRejectsLongReasonAndDisallowedStatus() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("RUNNING"));
        assertThat(biz(() -> service.takeover("9001", new TaskTakeoverRequest("r".repeat(201))), "A0403")
                .getMessage()).contains("reason must be at most 200 characters");

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("CREATED"));
        assertThat(biz(() -> service.takeover("9001", new TaskTakeoverRequest(null)), "A0430")
                .getMessage()).contains("task status does not allow takeover: CREATED");

        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(accessibleTask("SUCCEEDED"));
        assertThat(biz(() -> service.takeover("9001", null), "A0430")
                .getMessage()).contains("task status does not allow takeover: SUCCEEDED");
    }

    @Test
    void takeoverInvalidTaskId() {
        assertThat(biz(() -> service.takeover("bad", null), "A0402").getMessage()).contains("invalid taskId");
    }
}
