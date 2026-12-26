package com.yushou.api.admin.support;

import com.yushou.api.auth.service.TokenService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * ⚠ 二次验证接口（接口文档 2.9 / 5.5）的请求头门禁。
 *
 * <p>校验 {@code X-Reauth-Token}：非空、格式合法，并且必须是<b>当前登录用户</b>通过
 * {@code POST /api/auth/reauths}（或 {@code POST /api/auth/reauths/authorize} 的弹窗飞书授权流程）
 * 取得的真实一次性短时令牌：Redis 中归属当前 userId、5 分钟内有效、消费即失效
 * （{@link TokenService#consumeReauthToken(long, String)}）。</p>
 *
 * <p>错误码：缺失或校验不通过返回 A0340（需重新完成二次验证）；格式非法返回 A0402。</p>
 */
@Component
@RequiredArgsConstructor
public class ReauthGuard {

    public static final String HEADER = "X-Reauth-Token";
    private static final int MIN_LENGTH = 8;

    private final TokenService tokenService;

    public void require(String token) {
        if (token == null || token.isBlank()) {
            throw BizException.of(ErrorCode.REAUTH_REQUIRED, "missing " + HEADER);
        }
        String value = token.trim();
        if (value.length() < MIN_LENGTH || value.length() > 256 || !value.matches("[A-Za-z0-9._~-]+")) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "invalid " + HEADER + " format");
        }
        long userId = AdminAuthSupport.userId();
        if (!tokenService.consumeReauthToken(userId, value)) {
            throw BizException.of(ErrorCode.REAUTH_REQUIRED,
                    "invalid, expired or already used " + HEADER);
        }
    }
}
