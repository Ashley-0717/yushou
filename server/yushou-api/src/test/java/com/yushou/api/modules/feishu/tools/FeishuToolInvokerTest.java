package com.yushou.api.modules.feishu.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 16.2 工具调用入口：门控、Schema、超时、幂等读重试、统一结果与 tool_call 审计。 */
class FeishuToolInvokerTest {

    private static final String CONTACT_SEARCH = "feishu_contact_search_user";
    private static final String SEND_TEXT = "feishu_im_send_text";
    private static final String SEND_CARD = "feishu_im_send_card";

    private AuditService auditService;

    @BeforeEach
    void setUp() {
        auditService = mock(AuditService.class);
    }

    private FeishuToolAdapter adapter(String name, FeishuToolResult... results) {
        FeishuToolAdapter adapter = mock(FeishuToolAdapter.class);
        when(adapter.names()).thenReturn(Set.of(name));
        if (results.length == 1) {
            when(adapter.invoke(eq(name), any(), any())).thenReturn(results[0]);
        } else if (results.length > 1) {
            FeishuToolResult[] rest = new FeishuToolResult[results.length - 1];
            System.arraycopy(results, 1, rest, 0, rest.length);
            when(adapter.invoke(eq(name), any(), any())).thenReturn(results[0], rest);
        }
        return adapter;
    }

    private FeishuToolInvoker invoker(Executor executor, long readTimeoutMs, long writeTimeoutMs,
                                     int maxReadAttempts, long backoffBaseMs, FeishuToolAdapter... adapters) {
        return new FeishuToolInvoker(new FeishuToolRegistry(List.of(adapters)),
                new FeishuToolSchemaValidator(new ObjectMapper()), auditService, new ObjectMapper(),
                executor, readTimeoutMs, writeTimeoutMs, maxReadAttempts, backoffBaseMs);
    }

    private FeishuToolInvoker invoker(FeishuToolAdapter... adapters) {
        return invoker(Runnable::run, 2000L, 2000L, 3, 1L, adapters);
    }

    private Map<String, Object> args(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    @Test
    void agentCanCallReadToolAndAuditIsWritten() {
        FeishuToolAdapter contact = adapter(CONTACT_SEARCH, FeishuToolResult.ok(Map.of("users", List.of())));
        FeishuToolInvoker invoker = invoker(contact);

        FeishuToolResult result = invoker.invoke(CONTACT_SEARCH, args("query", "张三"),
                FeishuToolContext.agent(100L, 200L));

        assertThat(result.success()).isTrue();
        assertThat(result.data()).containsKey("users");
        ArgumentCaptor<String> digest = ArgumentCaptor.forClass(String.class);
        verify(auditService).recordOutcome(isNull(), eq(100L), eq(200L), eq("tool_call"), eq("MCP_TOOL"),
                eq(CONTACT_SEARCH), digest.capture(), eq(true), eq(""), eq(""), isNull(), isNull(), isNull());
        assertThat(digest.getValue()).contains("argumentKeys").contains("latencyMs").contains("query");
    }

    @Test
    void agentCannotCallRequiresConfirmationTool() {
        FeishuToolAdapter im = adapter(SEND_TEXT, FeishuToolResult.ok(Map.of("messageId", "om_1")));
        FeishuToolInvoker invoker = invoker(im);

        FeishuToolResult result = invoker.invoke(SEND_TEXT,
                args("receiveIdType", "open_id", "receiveId", "ou_1", "text", "hi",
                        "idempotencyKey", "idem-000001"), FeishuToolContext.agent(100L, 200L));

        assertThat(result.success()).isFalse();
        assertThat(result.errorCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        verify(im, never()).invoke(anyString(), any(), any());
        verify(auditService).recordOutcome(isNull(), eq(100L), eq(200L), eq("tool_call"), eq("MCP_TOOL"),
                eq(SEND_TEXT), anyString(), eq(false), eq(ErrorCode.FORBIDDEN.getCode()), anyString(),
                isNull(), isNull(), isNull());
    }

    @Test
    void confirmationExecutorCanCallWriteTool() {
        FeishuToolAdapter im = adapter(SEND_TEXT, FeishuToolResult.ok(Map.of("messageId", "om_1")));
        FeishuToolInvoker invoker = invoker(im);

        FeishuToolResult result = invoker.invoke(SEND_TEXT,
                args("receiveIdType", "open_id", "receiveId", "ou_1", "text", "hi",
                        "idempotencyKey", "idem-000001"),
                FeishuToolContext.confirmationExecutor(100L, 200L, 77L));

        assertThat(result.success()).isTrue();
        ArgumentCaptor<String> digest = ArgumentCaptor.forClass(String.class);
        verify(auditService).recordOutcome(isNull(), eq(100L), eq(200L), eq("tool_call"), eq("MCP_TOOL"),
                eq(SEND_TEXT), digest.capture(), eq(true), eq(""), eq(""), isNull(), eq(200L), isNull());
        assertThat(digest.getValue()).contains("confirmationId").contains("77");
    }

    @Test
    void systemProgressNotificationToSelfIsTheOnlyAgentSideException() {
        FeishuToolAdapter card = adapter(SEND_CARD, FeishuToolResult.ok(Map.of("messageId", "om_card")));
        FeishuToolInvoker invoker = invoker(card);
        Map<String, Object> arguments = args("receiveIdType", "open_id", "receiveId", "ou_self",
                "card", Map.of("type", "template"), "idempotencyKey", "idem-000002");

        FeishuToolResult self = invoker.invoke(SEND_CARD, arguments,
                new FeishuToolContext(FeishuToolContext.CallSource.SYSTEM_NOTIFICATION,
                        100L, 200L, null, "ou_self", null, null));
        FeishuToolResult other = invoker.invoke(SEND_CARD, arguments,
                new FeishuToolContext(FeishuToolContext.CallSource.SYSTEM_NOTIFICATION,
                        100L, 200L, null, "ou_other", null, null));

        assertThat(self.success()).isTrue();
        assertThat(other.success()).isFalse();
        assertThat(other.errorCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        verify(card, times(1)).invoke(anyString(), any(), any());
    }

    @Test
    void v11ContractPlaceholdersAreNotInvokable() {
        FeishuToolInvoker invoker = invoker();

        for (String name : List.of("feishu_approval_*", "feishu_minutes_get_transcript",
                "feishu_docs_upload_file")) {
            FeishuToolResult result = invoker.invoke(name, Map.of(),
                    FeishuToolContext.confirmationExecutor(100L, 200L, 1L));
            assertThat(result.success()).as(name).isFalse();
            assertThat(result.errorCode()).as(name).isEqualTo(ErrorCode.FORBIDDEN.getCode());
        }
    }

    @Test
    void schemaFailureIsMappedToUnifiedResult() {
        FeishuToolAdapter im = adapter(SEND_TEXT, FeishuToolResult.ok(Map.of()));
        FeishuToolInvoker invoker = invoker(im);

        FeishuToolResult result = invoker.invoke(SEND_TEXT, args("receiveIdType", "open_id"),
                FeishuToolContext.confirmationExecutor(100L, 200L, 1L));

        assertThat(result.errorCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());
        verify(im, never()).invoke(anyString(), any(), any());
    }

    @Test
    void onlyIdempotentReadRetriesTransientFailures() {
        FeishuToolAdapter contact = adapter(CONTACT_SEARCH,
                FeishuToolResult.fail(ErrorCode.FEISHU_API_ERROR.getCode(), "temporary"),
                FeishuToolResult.fail(ErrorCode.FEISHU_RATE_LIMITED.getCode(), "busy"),
                FeishuToolResult.ok(Map.of("users", List.of())));
        FeishuToolAdapter im = adapter(SEND_TEXT,
                FeishuToolResult.fail(ErrorCode.FEISHU_API_ERROR.getCode(), "temporary"),
                FeishuToolResult.ok(Map.of("messageId", "om_1")));
        FeishuToolInvoker invoker = invoker(contact, im);

        FeishuToolResult read = invoker.invoke(CONTACT_SEARCH, args("query", "张三"),
                FeishuToolContext.agent(100L, 200L));
        FeishuToolResult write = invoker.invoke(SEND_TEXT,
                args("receiveIdType", "open_id", "receiveId", "ou_1", "text", "hi",
                        "idempotencyKey", "idem-000001"),
                FeishuToolContext.confirmationExecutor(100L, 200L, 1L));

        assertThat(read.success()).isTrue();
        verify(contact, times(3)).invoke(eq(CONTACT_SEARCH), any(), any());
        assertThat(write.errorCode()).isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());
        verify(im, times(1)).invoke(eq(SEND_TEXT), any(), any());
    }

    @Test
    void bizExceptionFromPortIsMappedToResultAndNeverLeaks() {
        FeishuToolAdapter contact = adapter(CONTACT_SEARCH);
        when(contact.invoke(eq(CONTACT_SEARCH), any(), any()))
                .thenThrow(BizException.of(ErrorCode.PARAM_INVALID, "bad query"));
        FeishuToolInvoker invoker = invoker(contact);

        FeishuToolResult result = invoker.invoke(CONTACT_SEARCH, args("query", "张三"),
                FeishuToolContext.agent(100L, 200L));

        assertThat(result.success()).isFalse();
        assertThat(result.errorCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    void timeoutMapsToB0100() {
        ExecutorService slow = Executors.newSingleThreadExecutor();
        try {
            FeishuToolAdapter contact = adapter(CONTACT_SEARCH);
            when(contact.invoke(eq(CONTACT_SEARCH), any(), any())).thenAnswer(invocation -> {
                Thread.sleep(150L);
                return FeishuToolResult.ok(Map.of());
            });
            FeishuToolInvoker invoker = invoker(slow, 30L, 30L, 1, 1L, contact);

            FeishuToolResult result = invoker.invoke(CONTACT_SEARCH, args("query", "张三"),
                    FeishuToolContext.agent(100L, 200L));

            assertThat(result.errorCode()).isEqualTo(ErrorCode.TIMEOUT.getCode());
        } finally {
            slow.shutdownNow();
        }
    }

    @Test
    void unknownToolMapsToA0420() {
        FeishuToolInvoker invoker = invoker();

        FeishuToolResult result = invoker.invoke("not_a_tool", Map.of(), FeishuToolContext.agent(100L, 200L));

        assertThat(result.errorCode()).isEqualTo(ErrorCode.NOT_FOUND.getCode());
    }
}
