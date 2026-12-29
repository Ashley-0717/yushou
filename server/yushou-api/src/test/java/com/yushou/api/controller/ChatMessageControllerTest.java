package com.yushou.api.controller;

import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.conversation.controller.ChatMessageController;
import com.yushou.api.conversation.dto.FeedbackResponse;
import com.yushou.api.conversation.service.ConversationService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatMessageControllerTest {

    private ConversationService conversationService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        conversationService = mock(ConversationService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new ChatMessageController(conversationService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void feedbackLikeReturns200() throws Exception {
        when(conversationService.submitFeedback(eq("m2"), any()))
                .thenReturn(new FeedbackResponse("77", "m2", "LIKE", "2026-12-29 00:00:00"));
        mockMvc.perform(post("/api/messages/m2/feedbacks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"feedbackType\":\"LIKE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.feedbackId").value("77"))
                .andExpect(jsonPath("$.data.feedbackType").value("LIKE"));
    }

    @Test
    void feedbackDislikeWithoutReasonReturnsA0401() throws Exception {
        when(conversationService.submitFeedback(eq("m2"), any()))
                .thenThrow(new BizException(ErrorCode.PARAM_MISSING, "reasonCode is required for DISLIKE"));
        mockMvc.perform(post("/api/messages/m2/feedbacks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"feedbackType\":\"DISLIKE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
    }

    @Test
    void feedbackGeneratingReturnsA0430() throws Exception {
        when(conversationService.submitFeedback(eq("m2"), any()))
                .thenThrow(new BizException(ErrorCode.STATE_CONFLICT, "message is still generating"));
        mockMvc.perform(post("/api/messages/m2/feedbacks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"feedbackType\":\"LIKE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("A0430"));
    }

    @Test
    void feedbackTypeInvalidReturnsA0402() throws Exception {
        when(conversationService.submitFeedback(eq("m2"), any()))
                .thenThrow(new BizException(ErrorCode.PARAM_INVALID, "unsupported feedbackType"));
        mockMvc.perform(post("/api/messages/m2/feedbacks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"feedbackType\":\"BAD\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }
}
