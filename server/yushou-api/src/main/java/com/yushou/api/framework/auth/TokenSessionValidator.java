package com.yushou.api.framework.auth;

/**
 * 会话有效性校验 SPI（由认证章节实现）：在 JWT 签名/过期校验通过后，进一步校验
 * jti 黑名单、sessionVersion、用户/租户状态等会话级状态。
 *
 * <p>未注册实现时（如单元测试）只做 JWT 校验。</p>
 */
public interface TokenSessionValidator {

    /**
     * 校验当前令牌对应会话是否仍有效，返回刷新后的登录主体（如从数据库回填 deptId）。
     *
     * @param principal JWT 解析出的主体
     * @param path      当前请求路径（登出接口允许携带已拉黑令牌重复调用）
     * @return 生效的主体（不得为 null）
     * @throws com.yushou.common.exception.BizException 会话失效/用户禁用/租户停用等
     */
    UserPrincipal validate(UserPrincipal principal, String path);
}
