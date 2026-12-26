package com.yushou.api.auth.service;

import com.yushou.api.auth.dto.FeishuLoginRequest;
import com.yushou.api.auth.dto.LoginResponse;
import com.yushou.api.auth.dto.MeResponse;
import com.yushou.api.auth.dto.ReauthAuthorizeResponse;
import com.yushou.api.auth.dto.ReauthRequest;
import com.yushou.api.auth.dto.ReauthResponse;
import com.yushou.api.auth.dto.RefreshRequest;
import com.yushou.api.auth.dto.TokenResponse;
import com.yushou.model.entity.AppUser;

import java.util.List;
import java.util.Map;

/**
 * 第五章 认证与用户会话：5.1 登录、5.2 刷新、5.3 登出、5.4 当前用户、5.5 二次验证。
 */
public interface AuthService {

    /** 5.1 飞书登录 */
    LoginResponse login(FeishuLoginRequest request);

    /** 5.2 刷新令牌（旧 refreshToken 立即失效） */
    TokenResponse refresh(RefreshRequest request);

    /** 5.3 退出登录 */
    Map<String, Object> logout(String refreshToken);

    /** 5.4 当前用户 */
    MeResponse me();

    /** 5.5 高危操作二次验证：校验飞书新授权码归属当前用户后签发一次性短时令牌 */
    ReauthResponse reauth(ReauthRequest request);

    /**
     * 5.5 二次验证授权入口：真实模式返回飞书授权地址（弹窗内完成授权后由回调签发令牌）；
     * mock 模式直接签发一次性令牌，无需打开授权页。
     */
    ReauthAuthorizeResponse authorizeReauth();

    /**
     * 5.5 弹窗授权回调：校验授权码对应的飞书身份是否归属该用户，成功后签发一次性短时令牌。
     */
    ReauthResponse confirmFeishuReauth(long tenantId, long userId, String code);

    /**
     * JWT 过滤器调用：按当前数据库状态校验会话是否仍有效（状态、会话版本、租户状态），返回最新用户。
     */
    AppUser validateSession(String userIdRaw, String tenantIdRaw, int tokenSessionVersion);

    /** 供后续管理接口查询权限用/内部复用 */
    List<String> permissionsOf(long tenantId, long userId);
}
