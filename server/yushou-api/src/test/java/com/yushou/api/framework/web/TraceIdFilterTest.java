package com.yushou.api.framework.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.framework.auth.AuthProperties;
import com.yushou.api.framework.auth.JwtAuthFilter;
import com.yushou.api.auth.service.JwtService;
import com.yushou.api.auth.service.impl.JwtServiceImpl;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TraceIdFilterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private ApiProperties apiProperties;
    private MockMvc mockMvc;

    @RestController
    @RequestMapping("/api/test")
    static class EchoController {
        @GetMapping("/trace")
        public ApiResponse<Map<String, Object>> trace() {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("traceId", TraceContext.current());
            data.put("mdcTraceId", MDC.get(TraceContext.MDC_KEY));
            return ApiResponse.ok(data);
        }
    }

    @BeforeEach
    void setUp() {
        apiProperties = new ApiProperties();
        AuthProperties authProperties = new AuthProperties();
        JwtAuthFilter jwtAuthFilter = new JwtAuthFilter(
                new JwtServiceImpl("0123456789abcdef0123456789abcdef", 1), authProperties, MAPPER);
        mockMvc = MockMvcBuilders.standaloneSetup(new EchoController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter(), new ApiVersionFilter(apiProperties, MAPPER), jwtAuthFilter)
                .build();
    }

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    @Test
    void echoesValidIncomingTraceIdAndReturnsHeaders() throws Exception {
        String incoming = "0123456789ABCDEF0123456789ABCDEF";
        mockMvc.perform(get("/api/test/trace").header("X-Trace-Id", incoming))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Trace-Id", incoming.toLowerCase()))
                .andExpect(header().string("X-API-Version", "1.0"))
                .andExpect(jsonPath("$.traceId").value(incoming.toLowerCase()))
                .andExpect(jsonPath("$.data.traceId").value(incoming.toLowerCase()))
                .andExpect(jsonPath("$.data.mdcTraceId").value(incoming.toLowerCase()));
        // 请求结束后上下文被清理
        assertThat(TraceContext.current()).isNull();
        assertThat(MDC.get(TraceContext.MDC_KEY)).isNull();
    }

    @Test
    void generatesTraceIdWhenHeaderMissingOrInvalid() throws Exception {
        mockMvc.perform(get("/api/test/trace"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.traceId").isNotEmpty());

        mockMvc.perform(get("/api/test/trace").header("X-Trace-Id", "not-a-trace-id"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.traceId").isNotEmpty())
                .andExpect(jsonPath("$.traceId").value(
                        org.hamcrest.Matchers.matchesPattern("[0-9a-f]{32}")));
    }

    @Test
    void unsupportedVersionReturnsA0403WithTraceHeaderAligned() throws Exception {
        mockMvc.perform(get("/api/test/trace").header("X-API-Version", "2.0"))
                .andExpect(status().isBadRequest())
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.errorCode").value("A0403"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
        assertThat(TraceContext.current()).isNull();
    }

    @Test
    void missingVersionRejectedOnlyWhenRequired() throws Exception {
        mockMvc.perform(get("/api/test/trace").header("X-API-Version", "1.0"))
                .andExpect(status().isOk());

        apiProperties.setRequireVersion(true);
        AuthProperties authProperties = new AuthProperties();
        JwtAuthFilter jwtAuthFilter = new JwtAuthFilter(
                new JwtServiceImpl("0123456789abcdef0123456789abcdef", 1), authProperties, MAPPER);
        MockMvc strictMvc = MockMvcBuilders.standaloneSetup(new EchoController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter(), new ApiVersionFilter(apiProperties, MAPPER), jwtAuthFilter)
                .build();
        strictMvc.perform(get("/api/test/trace"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"));
        strictMvc.perform(get("/api/test/trace").header("X-API-Version", "1.0"))
                .andExpect(status().isOk());
    }

    @Test
    void webhooksAreExcludedFromVersionCheck() throws Exception {
        MockMvc webhookMvc = MockMvcBuilders.standaloneSetup(new WebhookController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter(), new ApiVersionFilter(apiProperties, MAPPER),
                        new JwtAuthFilter(new JwtServiceImpl("0123456789abcdef0123456789abcdef", 1),
                                new AuthProperties(), MAPPER))
                .build();
        webhookMvc.perform(get("/api/webhooks/feishu/events").header("X-API-Version", "9.9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challenge").value("ok"));
    }

    @RestController
    @RequestMapping("/api/webhooks/feishu")
    static class WebhookController {
        @GetMapping("/events")
        public Map<String, String> events() {
            return Map.of("challenge", "ok");
        }
    }
}
