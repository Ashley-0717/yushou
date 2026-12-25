package com.yushou.api.modules.feishu.webhook;

import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.modules.feishu.webhook.service.FeishuWebhookService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 16.1 控制器契约单测：原始请求体与 X-Lark 头透传、直接返回飞书协议 JSON（不套统一信封）、异常兜底 500。
 */
class FeishuWebhookControllerTest {

    private FeishuWebhookService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(FeishuWebhookService.class);
        // 使用标准 MVC 默认消息转换器（含 StringHttpMessageConverter，与生产一致按原文接收 @RequestBody String）
        mockMvc = MockMvcBuilders.standaloneSetup(new FeishuWebhookController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void forwardsHeadersAndRawBodyAndReturnsProtocolJsonWithoutEnvelope() throws Exception {
        String rawBody = "{\"encrypt\":\"abc\"}";
        when(service.handle("1766471340", "nonce-1", "sig-1", rawBody))
                .thenReturn(FeishuWebhookResult.success());

        mockMvc.perform(post("/api/webhooks/feishu/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Lark-Request-Timestamp", "1766471340")
                        .header("X-Lark-Request-Nonce", "nonce-1")
                        .header("X-Lark-Signature", "sig-1")
                        .content(rawBody))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.msg").value("success"))
                .andExpect(jsonPath("$.errorCode").doesNotExist());

        verify(service).handle(eq("1766471340"), eq("nonce-1"), eq("sig-1"), eq(rawBody));
    }

    @Test
    void returnsChallengeResponseDirectly() throws Exception {
        when(service.handle(any(), any(), any(), eq("{}")))
                .thenReturn(new FeishuWebhookResult(HttpStatus.OK, Map.of("challenge", "3e8b1d")));

        mockMvc.perform(post("/api/webhooks/feishu/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challenge").value("3e8b1d"))
                .andExpect(jsonPath("$.code").doesNotExist())
                .andExpect(jsonPath("$.errorCode").doesNotExist());
    }

    @Test
    void rejectionStatusAndBodyArePassedThrough() throws Exception {
        when(service.handle(any(), any(), any(), any()))
                .thenReturn(FeishuWebhookResult.reject(HttpStatus.UNAUTHORIZED, "invalid signature"));

        mockMvc.perform(post("/api/webhooks/feishu/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("invalid signature"))
                .andExpect(jsonPath("$.errorCode").doesNotExist());
    }

    @Test
    void unexpectedExceptionBecomesProtocolJson500NotUnifiedEnvelope() throws Exception {
        when(service.handle(any(), any(), any(), any())).thenThrow(new IllegalStateException("boom"));

        mockMvc.perform(post("/api/webhooks/feishu/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.msg").value("internal error"))
                .andExpect(jsonPath("$.errorCode").doesNotExist());
    }
}
