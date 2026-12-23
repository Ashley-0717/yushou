package com.yushou.api.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.config.FeishuProperties;
import com.yushou.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 飞书 OIDC 登录：
 *   GET /api/auth/feishu/login     -> 302 到飞书授权页
 *   GET /api/auth/feishu/callback  -> 换 token 取用户信息，签发平台 JWT，302 回前端
 */
@Slf4j
@RestController
@RequestMapping("/api/auth/feishu")
@RequiredArgsConstructor
public class FeishuAuthController {

    private static final String STATE_PREFIX = "feishu:oauth:state:";

    private final FeishuProperties props;
    private final FeishuAuthService feishuAuthService;
    private final JwtService jwtService;
    private final StringRedisTemplate redisTemplate;

    @GetMapping("/login")
    public ResponseEntity<Void> login() {
        String state = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(STATE_PREFIX + state, "1", Duration.ofMinutes(10));
        String url = feishuAuthService.buildAuthorizeUrl(state);
        return ResponseEntity.status(HttpStatus.FOUND)
                .header("Location", url).build();
    }

    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String error) {
        if (error != null) {
            return redirectError("飞书授权被拒绝: " + error);
        }
        if (code == null || state == null) {
            return redirectError("缺少授权码或 state");
        }
        String saved = redisTemplate.opsForValue().getAndDelete(STATE_PREFIX + state);
        if (saved == null) {
            return redirectError("state 校验失败或已过期，请重新登录");
        }
        try {
            String userToken = feishuAuthService.exchangeCode(code);
            JsonNode user = feishuAuthService.getUserInfo(userToken);

            String openId = user.path("open_id").asText("");
            String unionId = user.path("union_id").asText("");
            String name = user.path("name").asText("");
            String email = user.path("enterprise_email").asText(
                    user.path("email").asText(""));

            Map<String, Object> claims = new HashMap<>();
            claims.put("openId", openId);
            claims.put("unionId", unionId);
            claims.put("name", name);
            claims.put("email", email);
            String token = jwtService.issue(unionId.isEmpty() ? openId : unionId, claims);

            String target = UriComponentsBuilder.fromUriString(props.getWebBaseUrl())
                    .queryParam("token", token)
                    .queryParam("name", java.net.URLEncoder.encode(name, java.nio.charset.StandardCharsets.UTF_8))
                    .build().toUriString();
            log.info("feishu login success: openId={}, name={}", openId, name);
            return ResponseEntity.status(HttpStatus.FOUND).header("Location", target).build();
        } catch (BizException e) {
            log.warn("feishu callback failed: {}", e.getMessage());
            return redirectError(e.getMessage());
        }
    }

    private ResponseEntity<Void> redirectError(String msg) {
        String target = UriComponentsBuilder.fromUriString(props.getWebBaseUrl())
                .queryParam("login_error", java.net.URLEncoder.encode(msg, java.nio.charset.StandardCharsets.UTF_8))
                .build().toUriString();
        return ResponseEntity.status(HttpStatus.FOUND).header("Location", target).build();
    }
}
