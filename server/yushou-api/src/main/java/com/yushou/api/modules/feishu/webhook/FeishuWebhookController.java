package com.yushou.api.modules.feishu.webhook;

import com.yushou.api.modules.feishu.webhook.service.FeishuWebhookService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 16.1 飞书事件订阅与卡片回调统一入口。
 *
 * <p>{@code POST /api/webhooks/feishu/events} 不受用户 JWT 与统一响应信封约束
 * （{@code JwtAuthFilter} 跳过、{@code SecurityConfig} 已放行 {@code /api/webhooks/**}）；
 * 直接接收原始请求体用于验签，并按飞书协议返回 {@code {"code":0,"msg":"success"}}、
 * {@code {"challenge":"..."}} 或拒绝响应。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/webhooks/feishu")
@RequiredArgsConstructor
public class FeishuWebhookController {

    private final FeishuWebhookService webhookService;

    @PostMapping(value = "/events", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> receive(
            @RequestHeader(value = "X-Lark-Request-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Lark-Request-Nonce", required = false) String nonce,
            @RequestHeader(value = "X-Lark-Signature", required = false) String signature,
            @RequestBody(required = false) String rawBody) {
        try {
            FeishuWebhookResult result = webhookService.handle(timestamp, nonce, signature, rawBody);
            return ResponseEntity.status(result.status())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(result.body());
        } catch (RuntimeException e) {
            // 回调入口必须返回飞书协议 JSON（不能落到统一信封）；不打印请求体/密钥
            log.error("feishu webhook unexpected error: {}", e.getClass().getSimpleName());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", 500);
            body.put("msg", "internal error");
            return ResponseEntity.internalServerError()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body);
        }
    }
}
