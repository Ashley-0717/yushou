package com.yushou.api.auth.service;

import com.yushou.api.auth.dto.RefreshContext;
import com.yushou.api.auth.dto.SessionSnapshot;
import com.yushou.api.auth.dto.TokenBundle;
import com.yushou.api.framework.auth.UserPrincipal;

import java.util.List;

/**
 * 令牌与会话存储（接口文档 2.8）：
 * accessToken 为 JWT（无状态，jti 黑名单 + sessionVersion 校验）；refreshToken 为一次性轮换的不透明串，存 Redis。
 * 键统一前缀 yushou:auth:。
 */
public interface TokenService {

    /** 登录：创建新会话并签发 accessToken + refreshToken */
    TokenBundle createSession(long userId, long tenantId, String deptId,
                              List<String> roles, int sessionVersion);

    /** 刷新：在已消费的旧 refreshToken 所属会话上继续签发新令牌 */
    TokenBundle rotateSession(RefreshContext ctx, String deptId, List<String> roles, int sessionVersion);

    /**
     * 消费 refreshToken（一次性轮换）：命中后立即删除，旧令牌作废；不存在/已用/过期抛 A0202。
     */
    RefreshContext consumeRefresh(String refreshToken);

    /** 登出：当前 accessToken jti 加入黑名单；撤销 session 下全部 accessToken 与 refreshToken */
    void logout(UserPrincipal user, String refreshToken);

    void revokeSession(String sessionId);

    boolean isBlacklisted(String jti);

    /** GET /api/auth/me 的 session 字段：loginAt 取会话记录，expiresAt 取当前 accessToken exp */
    SessionSnapshot sessionSnapshot(String jti, int sessionVersion, long tokenExpiresAt);

    /** 5.5：签发一次性二次验证令牌（存哈希，5 分钟有效） */
    String issueReauthToken(long userId);

    /** 供后续高危管理接口校验 X-Reauth-Token：一次性消费 */
    boolean consumeReauthToken(long userId, String reauthToken);
}
