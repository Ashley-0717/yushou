package com.yushou.api.controller;

import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.conversation.controller.ConversationController;
import com.yushou.api.conversation.dto.ConversationView;
import com.yushou.api.conversation.dto.SendMessageResponse;
import com.yushou.api.conversation.service.ConversationMessageService;
import com.yushou.api.conversation.service.ConversationService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ConversationControllerTest {

    private ConversationService conversationService;
    private ConversationMessageService messageService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        conversationService = mock(ConversationService.class);
        messageService = mock(ConversationMessageService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new ConversationController(conversationService, messageService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static ConversationView view(String id) {
        return new ConversationView(id, "新对话", "", 0, "", "2026-12-29 00:00:00", "2026-12-29 00:00:00", List.of());
    }

    @Test
    void createReturnsUnifiedEnvelope() throws Exception {
        when(conversationService.create(any())).thenReturn(view("9001"));
        mockMvc.perform(post("/api/conversations").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.conversationId").value("9001"));
    }

    @Test
    void listReturnsPageShape() throws Exception {
        when(conversationService.list(any(), any(), any(), any(), any()))
                .thenReturn(new PageResult<>(1, 20, 1, 1, List.of(view("9001"))));
        mockMvc.perform(get("/api/conversations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.pageNum").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.pages").value(1))
                .andExpect(jsonPath("$.data.list[0].conversationId").value("9001"));
    }

    @Test
    void detailNotFoundReturnsA0420() throws Exception {
        when(conversationService.detail("9999"))
                .thenThrow(new BizException(ErrorCode.NOT_FOUND, "conversation not found: 9999"));
        mockMvc.perform(get("/api/conversations/9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("A0420"));
    }

    @Test
    void sendMessageReturns202WithTaskId() throws Exception {
        when(messageService.send(eq("9001"), any()))
                .thenReturn(new SendMessageResponse("m1", "m2", "t1", "CREATED"));
        mockMvc.perform(post("/api/conversations/9001/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"年假怎么请\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.userMessageId").value("m1"))
                .andExpect(jsonPath("$.data.assistantMessageId").value("m2"))
                .andExpect(jsonPath("$.data.taskId").value("t1"));
    }

    @Test
    void sendMessageMissingContentReturnsA0401() throws Exception {
        when(messageService.send(eq("9001"), any()))
                .thenThrow(new BizException(ErrorCode.PARAM_MISSING, "content and attachments cannot both be empty"));
        mockMvc.perform(post("/api/conversations/9001/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void sendMessageForbiddenReturnsA0302() throws Exception {
        when(messageService.send(eq("9001"), any()))
                .thenThrow(new BizException(ErrorCode.DATA_FORBIDDEN, "conversation is not accessible"));
        mockMvc.perform(post("/api/conversations/9001/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"年假怎么请\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("A0302"));
    }

    @Test
    void deleteReturnsEmptyObject() throws Exception {
        when(conversationService.delete("9001")).thenReturn(Map.of());
        mockMvc.perform(delete("/api/conversations/9001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data").isMap())
                .andExpect(jsonPath("$.data").isEmpty());
    }
}
