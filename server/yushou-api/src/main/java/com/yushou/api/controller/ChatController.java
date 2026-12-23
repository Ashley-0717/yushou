package com.yushou.api.controller;

import com.yushou.api.llm.QwenService;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 对话入口（M1 最小版）：
 *   POST /api/chat         同步返回完整回复
 *   POST /api/chat/stream  SSE 流式返回，data: 每行一个 token 片段
 *
 * 请求体：{ "message": "...", "history": [{"role":"user","content":"..."}, ...] }
 * 会话持久化待 DB 设计落地后接入。
 */
@Slf4j
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private static final String SYSTEM_PROMPT =
            "你是「御助手」，企业级 AI 办公协作平台。回答简洁专业，使用中文。";

    private final QwenService qwenService;
    private final ExecutorService streamExecutor = Executors.newCachedThreadPool();

    public record ChatMessage(String role, String content) {}
    public record ChatRequest(String message, List<ChatMessage> history) {}

    @PostMapping
    public ApiResponse<Map<String, Object>> chat(@RequestBody ChatRequest req) {
        if (req.message() == null || req.message().isBlank()) {
            throw BizException.badRequest("message 不能为空");
        }
        Map<String, Object> data = new HashMap<>();
        data.put("reply", qwenService.chat(buildMessages(req)));
        return ApiResponse.ok(data);
    }

    @PostMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody ChatRequest req) {
        if (req.message() == null || req.message().isBlank()) {
            throw BizException.badRequest("message 不能为空");
        }
        SseEmitter emitter = new SseEmitter(180_000L);
        List<Map<String, Object>> messages = buildMessages(req);
        streamExecutor.submit(() -> {
            try {
                qwenService.stream(messages,
                        delta -> {
                            try {
                                emitter.send(SseEmitter.event().data(delta));
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        },
                        emitter::complete,
                        err -> {
                            try {
                                emitter.send(SseEmitter.event().name("error").data(err));
                                emitter.complete();
                            } catch (Exception ignored) {
                            }
                        });
            } catch (Exception e) {
                try {
                    emitter.send(SseEmitter.event().name("error").data("流式调用异常: " + e.getMessage()));
                    emitter.complete();
                } catch (Exception ignored) {
                }
            }
        });
        return emitter;
    }

    private List<Map<String, Object>> buildMessages(ChatRequest req) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", SYSTEM_PROMPT));
        if (req.history() != null) {
            for (ChatMessage m : req.history()) {
                if ("user".equals(m.role()) || "assistant".equals(m.role())) {
                    messages.add(Map.of("role", m.role(), "content", m.content()));
                }
            }
        }
        messages.add(Map.of("role", "user", "content", req.message()));
        return messages;
    }
}
