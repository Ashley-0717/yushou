package com.yushou.api.auth.controller;

import com.yushou.api.auth.dto.FeishuLoginRequest;
import com.yushou.api.auth.dto.LoginResponse;
import com.yushou.api.auth.dto.ReauthResponse;
import com.yushou.api.auth.service.AuthService;
import com.yushou.api.auth.service.FeishuAuthService;
import com.yushou.api.auth.service.JwtService;
import com.yushou.api.auth.support.ReauthFlow;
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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * 飞书 OIDC 登录入口（保留给仍使用 {@code ?token=} 的前端）：
 *   GET /api/auth/feishu/login     -> 302 到飞书授权页
 *   GET /api/auth/feishu/callback  -> 走第五章正式登录链路签发平台 accessToken，302 回前端
 *
 * <p>历史问题：旧版 callback 在拿到飞书身份后直接用 {@link JwtService#issue(String, java.util.Map)}
 * 自签令牌，以 open_id / union_id 作 sub，且 claims 里没有 tenantId。第五章上线后各业务模块
 * （第十四/十五章等）都要求 JWT 中 tenantId / userId 为数值型雪花 ID，旧令牌会在业务层
 * 抛 A0230「当前会话已失效」，租户隔离也无从谈起。</p>
 *
 * <p>修复：callback 统一委托 {@link AuthService#login}，由第五章 {@code TokenService.createSession}
 * 签发 sub=数值 userId、tenantId=数值 tenantId、带 jti/sessionVersion 的正式 accessToken，
 * 并纳入 jti 黑名单与 refreshToken 轮换体系。回调同时回传 {@code ?refresh_token=} 供前端静默续期。
 * 前端拿到的 {@code ?token=} 因此与
 * {@code POST /api/auth/feishu_login} 完全等价；已签发的旧令牌由 JwtAuthFilter 的
 * 数值型 claim 门禁与 AuthSessionValidator 明确拒绝（A0202）。</p>
 *
 * <p>配置口径：/login 授权页读 {@code yushou.feishu.*}（FeishuProperties），正式登录链路
 * 换 code 读 {@code yushou.auth.feishu.*}（AuthProperties.Feishu）；两组配置在 application.yml
 * 中绑定同一批 {@code FEISHU_APP_ID / FEISHU_APP_SECRET / FEISHU_REDIRECT_URI} 环境变量，
 * 生产只需保证该组环境变量与飞书开放平台登记值一致。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/auth/feishu")
@RequiredArgsConstructor
public class FeishuAuthController {

    private static final String STATE_PREFIX = "feishu:oauth:state:";

    private final FeishuProperties props;
    private final FeishuAuthService feishuAuthService;
    private final AuthService authService;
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
        // 二次验证（5.5 弹窗授权）与登录共用同一回调地址：state 带 ReauthFlow.STATE_MARK 标记，
        // 同时兼容上线窗口内未带标记但 Redis 仍有 reauth 记录的旧 state，互不串用
        boolean reauth = ReauthFlow.isReauthState(state);
        if (error != null) {
            // 用户拒绝授权 / 飞书返回错误：二次验证流程必须回 /reauth/callback#reauth_error，
            // 不能落到 /?login_error（否则前端会按登录失败处理并清空现有登录态，BUG-R2-001）
            if (reauth || consumeReauthState(state) != null) {
                return redirectReauthError("飞书授权被拒绝: " + error);
            }
            return redirectError("飞书授权被拒绝: " + error);
        }
        if (code == null || state == null) {
            return reauth ? redirectReauthError("缺少授权码或 state") : redirectError("缺少授权码或 state");
        }
        String reauthSaved = consumeReauthState(state);
        if (reauthSaved != null) {
            return completeReauth(code, state, reauthSaved);
        }
        if (reauth) {
            // state 已过期 / 不存在，但按标记仍属二次验证流程
            return redirectReauthError("二次验证 state 校验失败或已过期，请重新发起二次验证");
        }
        String saved = redisTemplate.opsForValue().getAndDelete(STATE_PREFIX + state);
        if (saved == null) {
            return redirectError("state 校验失败或已过期，请重新登录");
        }
        try {
            // 不再自签旧 JWT：统一走第五章 5.1 正式登录，令牌携带数值型 tenantId / userId
            LoginResponse login = authService.login(new FeishuLoginRequest(code, props.getRedirectUri()));
            String token = login.accessToken();
            String refreshToken = login.refreshToken();
            String name = login.user() == null ? "" : login.user().name();

            // 同时回传 refreshToken：前端在 accessToken 过期后静默调用 POST /api/auth/refresh 续期，
            // 仅当 refreshToken 也失效（超过 7 天或已吊销）时才引导用户重新飞书登录。
            String target = UriComponentsBuilder.fromUriString(props.getWebBaseUrl())
                    .queryParam("token", token)
                    .queryParam("refresh_token", refreshToken)
                    .queryParam("name", URLEncoder.encode(name, StandardCharsets.UTF_8))
                    .build().toUriString();
            log.info("feishu oidc login success via chapter5 auth: userId={}, name={}",
                    login.user() == null ? "" : login.user().userId(), name);
            return ResponseEntity.status(HttpStatus.FOUND).header("Location", target).build();
        } catch (BizException e) {
            log.warn("feishu oidc callback failed: state={}, errorCode={}, reason={}",
                    state, e.getErrorCode(), e.getMessage());
            // 面向用户展示 userTip（中文），研发 reason 只落日志，避免英文报错直出登录页
            String tip = e.getUserTip() == null || e.getUserTip().isBlank() ? e.getMessage() : e.getUserTip();
            return redirectError(tip);
        }
    }

    /**
     * 5.5 弹窗授权回调：state 里绑定发起人的 tenantId:userId，换码校验 open_id 归属该用户后
     * 签发一次性二次验证令牌，302 回前端 {@code /reauth/callback#reauth_token=...&expires_in=...}。
     * 令牌放在 URL fragment，不进入服务端访问日志。
     */
    private ResponseEntity<Void> completeReauth(String code, String state, String saved) {
        long[] ids = ReauthFlow.decode(saved);
        if (ids == null) {
            log.warn("feishu reauth state invalid: state={}", state);
            return redirectReauthError("二次验证 state 无效，请重新验证");
        }
        try {
            ReauthResponse result = authService.confirmFeishuReauth(ids[0], ids[1], code);
            String target = trimTrailingSlash(props.getWebBaseUrl())
                    + "/reauth/callback#reauth_token=" + URLEncoder.encode(result.reauthToken(), StandardCharsets.UTF_8)
                    + "&expires_in=" + result.expiresIn();
            log.info("feishu reauth success: tenantId={}, userId={}", ids[0], ids[1]);
            return ResponseEntity.status(HttpStatus.FOUND).header("Location", target).build();
        } catch (BizException e) {
            log.warn("feishu reauth failed: state={}, errorCode={}, reason={}",
                    state, e.getErrorCode(), e.getMessage());
            String tip = e.getUserTip() == null || e.getUserTip().isBlank() ? e.getMessage() : e.getUserTip();
            return redirectReauthError(tip);
        }
    }

    /** 消费二次验证 state（一次性）；无记录返回 null。 */
    private String consumeReauthState(String state) {
        if (state == null || state.isBlank()) {
            return null;
        }
        return redisTemplate.opsForValue().getAndDelete(ReauthFlow.STATE_PREFIX + state);
    }

    private ResponseEntity<Void> redirectReauthError(String msg) {
        String target = trimTrailingSlash(props.getWebBaseUrl())
                + "/reauth/callback#reauth_error=" + URLEncoder.encode(msg, StandardCharsets.UTF_8);
        return ResponseEntity.status(HttpStatus.FOUND).header("Location", target).build();
    }

    private static String trimTrailingSlash(String url) {
        return url == null ? "" : url.replaceAll("/+$", "");
    }

    private ResponseEntity<Void> redirectError(String msg) {
        String target = UriComponentsBuilder.fromUriString(props.getWebBaseUrl())
                .queryParam("login_error", URLEncoder.encode(msg, StandardCharsets.UTF_8))
                .build().toUriString();
        return ResponseEntity.status(HttpStatus.FOUND).header("Location", target).build();
    }
}
