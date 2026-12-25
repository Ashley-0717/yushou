package com.yushou.api.auth.service;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 飞书 OIDC：授权码换 user_access_token，再取用户信息。
 * 端点见 https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/authen-v1/oidc-access_token
 */
public interface FeishuAuthService {

    /** 授权码 -> user_access_token（OIDC 换 token 接口要求 Authorization: Bearer app_access_token） */
    String exchangeCode(String code);

    /** user_access_token -> 用户信息（open_id/union_id/name/email/mobile） */
    JsonNode getUserInfo(String userAccessToken);

    String buildAuthorizeUrl(String state);
}
