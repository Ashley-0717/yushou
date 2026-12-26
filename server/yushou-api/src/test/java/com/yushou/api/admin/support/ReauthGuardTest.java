package com.yushou.api.admin.support;

import com.yushou.api.auth.service.TokenService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 二次验证门禁（接口文档 5.5）：必须消费当前用户在 Redis 中真实存在的一次性令牌。 */
class ReauthGuardTest {

    private TokenService tokenService;
    private ReauthGuard guard;

    @BeforeEach
    void setUp() {
        tokenService = mock(TokenService.class);
        guard = new ReauthGuard(tokenService);
        AuthContext.set(new UserPrincipal("1001", "100100", "", "管理员", "", null, null, 0));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    @Test
    void missingTokenRequiresReauth() {
        assertThatThrownBy(() -> guard.require(null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0340"));
        assertThatThrownBy(() -> guard.require("   "))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0340"));
        verifyNoInteractions(tokenService);
    }

    @Test
    void malformedTokenIsParamInvalid() {
        assertThatThrownBy(() -> guard.require("short"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0402"));
        assertThatThrownBy(() -> guard.require("has space token"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0402"));
    }

    @Test
    void consumesRealTokenForCurrentUser() {
        when(tokenService.consumeReauthToken(1001L, "ra_valid-token")).thenReturn(true);

        guard.require(" ra_valid-token ");

        verify(tokenService).consumeReauthToken(1001L, "ra_valid-token");
    }

    @Test
    void rejectsUnknownExpiredOrAlreadyConsumedToken() {
        when(tokenService.consumeReauthToken(1001L, "ra_expired-token")).thenReturn(false);

        assertThatThrownBy(() -> guard.require("ra_expired-token"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0340"));
    }
}
