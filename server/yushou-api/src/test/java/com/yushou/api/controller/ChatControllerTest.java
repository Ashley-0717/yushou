package com.yushou.api.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.llm.listener.QwenStreamListener;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private QwenService qwenService;
    private ChatController controller;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        qwenService = mock(QwenService.class);
        controller = new ChatController(qwenService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        controller.shutdown();
    }

    @Test
    @SuppressWarnings("unchecked")
    void chat_returnsUnifiedEnvelopeWithModelMetadataAndBuildsMessages() throws Exception {
        QwenChatResult result = new QwenChatResult("你好，我是御助手", "qwen-plus", "stop",
                new QwenChatResult.TokenUsage(10, 5, 15), 42L, false);
        when(qwenService.chat(anyList())).thenReturn(result);

        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"你好\",\"history\":[{\"role\":\"assistant\",\"content\":\"上一轮\"},{\"role\":\"user\",\"content\":\"上一问\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.errorMessage").value("success"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.reply").value("你好，我是御助手"))
                .andExpect(jsonPath("$.data.model").value("qwen-plus"))
                .andExpect(jsonPath("$.data.finishReason").value("stop"))
                .andExpect(jsonPath("$.data.usage.totalTokens").value(15))
                .andExpect(jsonPath("$.data.fallback").value(false));

        ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
        verify(qwenService).chat(captor.capture());
        List<Map<String, Object>> messages = captor.getValue();
        assertThat(messages).hasSize(4);
        assertThat(messages.get(0)).containsEntry("role", "system");
        assertThat(messages.get(1)).containsEntry("role", "assistant").containsEntry("content", "上一轮");
        assertThat(messages.get(2)).containsEntry("role", "user").containsEntry("content", "上一问");
        assertThat(messages.get(3)).containsEntry("role", "user").containsEntry("content", "你好");
    }

    @Test
    void chat_returnsA0401WhenMessageBlank() throws Exception {
        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"))
                .andExpect(jsonPath("$.userTip").value("请补全必填信息后重试。"));
        verifyNoInteractions(qwenService);
    }

    @Test
    void chat_returnsA0403WhenMessageTooLong() throws Exception {
        String body = mapper.writeValueAsString(Map.of("message", "a".repeat(4001)));
        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"))
                .andExpect(jsonPath("$.userTip").value("输入内容过长，请精简后重试。"));
        verifyNoInteractions(qwenService);
    }

    @Test
    void chat_returnsC0101EnvelopeWhenModelUnavailable() throws Exception {
        when(qwenService.chat(anyList())).thenThrow(new BizException(
                "C0101", "qwen upstream error HTTP 503: busy",
                QwenService.USER_TIP_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE));

        mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"你好\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("C0101"))
                .andExpect(jsonPath("$.userTip").value(QwenService.USER_TIP_UNAVAILABLE))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void stream_emitsJsonDeltasThenDoneEvent() throws Exception {
        doAnswer(invocation -> {
            QwenStreamListener listener = invocation.getArgument(1);
            listener.onDelta("你");
            listener.onDelta("好");
            listener.onComplete(new QwenChatResult("你好", "qwen-turbo", "stop",
                    new QwenChatResult.TokenUsage(5, 2, 7), 12L, true));
            return null;
        }).when(qwenService).stream(anyList(), any(QwenStreamListener.class));

        MvcResult result = mockMvc.perform(post("/api/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"你好\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult dispatched = mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andReturn();
        String body = dispatched.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body)
                .contains("\"delta\":\"你\"")
                .contains("\"delta\":\"好\"")
                .contains("event:done")
                .contains("\"model\":\"qwen-turbo\"")
                .contains("\"fallback\":true");
    }

    @Test
    void stream_emitsStructuredErrorEvent() throws Exception {
        doAnswer(invocation -> {
            QwenStreamListener listener = invocation.getArgument(1);
            listener.onDelta("部分内容");
            listener.onError(new BizException("C0102", "qwen stream error payload: interrupted",
                    QwenService.USER_TIP_ABNORMAL, HttpStatus.BAD_GATEWAY));
            return null;
        }).when(qwenService).stream(anyList(), any(QwenStreamListener.class));

        MvcResult result = mockMvc.perform(post("/api/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"你好\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult dispatched = mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andReturn();
        String body = dispatched.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body)
                .contains("\"delta\":\"部分内容\"")
                .contains("event:error")
                .contains("\"errorCode\":\"C0102\"")
                .contains("\"userTip\":\"" + QwenService.USER_TIP_ABNORMAL + "\"");
    }

    @Test
    void stream_returnsA0401WhenMessageBlankBeforeStartingSse() throws Exception {
        mockMvc.perform(post("/api/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
        verifyNoInteractions(qwenService);
    }
}
