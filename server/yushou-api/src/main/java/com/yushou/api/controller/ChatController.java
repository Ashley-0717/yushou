package com.yushou.api.controller;

import com.yushou.api.llm.listener.QwenStreamListener;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.exception.BizException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 对话入口（M1 最小版，Qwen 模型网关）：
 *   POST /api/chat         同步返回完整回复及模型/用量/耗时元数据
 *   POST /api/chat/stream  SSE 流式：data:{"delta":"..."}，结束 event:done，失败 event:error
 *
 * 请求体：{ "message": "...", "history": [{"role":"user","content":"..."}, ...] }
 * 会话持久化待 DB 设计落地后接入；当前为临时对话端点。
 */
@Slf4j
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final String SYSTEM_PROMPT =
            "你是「御助手」，企业级 AI 办公协作平台。回答简洁专业，使用中文。";
    private static final int MAX_HISTORY_MESSAGES = 20;
    private static final int MAX_CONTENT_LENGTH = 4000;
    private static final long STREAM_TIMEOUT_MILLIS = 180_000L;

    private final QwenService qwenService;
    private final ExecutorService streamExecutor;

    public ChatController(QwenService qwenService) {
        this.qwenService = qwenService;
        AtomicInteger sequence = new AtomicInteger();
        this.streamExecutor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "yushou-sse-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    public void shutdown() {
        streamExecutor.shutdown();
    }

    public record ChatMessage(String role, String content) {
    }

    public record ChatRequest(String message, List<ChatMessage> history) {
    }

    @PostMapping
    public ApiResponse<QwenChatResult> chat(@RequestBody ChatRequest request) {
        validate(request);
        List<Map<String, Object>> messages = buildMessages(request);
        return ApiResponse.ok(qwenService.chat(messages));
    }

    @PostMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody ChatRequest request) {
        validate(request);
        List<Map<String, Object>> messages = buildMessages(request);
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MILLIS);
        streamExecutor.submit(() -> qwenService.stream(messages, new QwenStreamListener() {
            @Override
            public void onDelta(String delta) {
                try {
                    emitter.send(SseEmitter.event().data(Map.of("delta", delta)));
                } catch (Exception e) {
                    // 交由网关识别为客户端中断：不再重试/切换模型
                    throw new IllegalStateException("SSE client disconnected", e);
                }
            }

            @Override
            public void onComplete(QwenChatResult result) {
                Map<String, Object> done = new LinkedHashMap<>();
                done.put("model", result.model());
                done.put("finishReason", result.finishReason());
                done.put("usage", result.usage());
                done.put("latencyMs", result.latencyMs());
                done.put("fallback", result.fallback());
                try {
                    emitter.send(SseEmitter.event().name("done").data(done));
                    emitter.complete();
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            }

            @Override
            public void onError(BizException error) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("errorCode", error.getErrorCode());
                payload.put("errorMessage", error.getMessage());
                payload.put("userTip", error.getUserTip());
                log.warn("chat stream failed code={} message={}", error.getErrorCode(), error.getMessage());
                try {
                    emitter.send(SseEmitter.event().name("error").data(payload));
                    emitter.complete();
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            }
        }));
        return emitter;
    }

    private void validate(ChatRequest request) {
        if (request == null || request.message() == null || request.message().isBlank()) {
            throw BizException.badRequest("message 不能为空");
        }
        ensureLength(request.message(), "message");
        if (request.history() != null) {
            for (ChatMessage item : request.history()) {
                if (item != null && item.content() != null) {
                    ensureLength(item.content(), "history.content");
                }
            }
        }
    }

    private void ensureLength(String content, String field) {
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new BizException("A0403", field + " 长度不能超过 " + MAX_CONTENT_LENGTH + " 字",
                    "输入内容过长，请精简后重试。", HttpStatus.BAD_REQUEST);
        }
    }

    private List<Map<String, Object>> buildMessages(ChatRequest request) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", SYSTEM_PROMPT));
        if (request.history() != null) {
            List<ChatMessage> history = request.history();
            int from = Math.max(0, history.size() - MAX_HISTORY_MESSAGES);
            for (int i = from; i < history.size(); i++) {
                ChatMessage item = history.get(i);
                if (item == null || item.content() == null || item.content().isBlank()) {
                    continue;
                }
                if ("user".equals(item.role()) || "assistant".equals(item.role())) {
                    messages.add(Map.of("role", item.role(), "content", item.content()));
                }
            }
        }
        messages.add(Map.of("role", "user", "content", request.message()));
        return messages;
    }
}
