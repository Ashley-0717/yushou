package com.yushou.api.admin.service;

import com.yushou.api.admin.support.AdminAuthSupport;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.AdminIds;
import com.yushou.api.admin.support.AdminPage;
import com.yushou.api.admin.support.Masking;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminSupportTest {

    @Test
    void secretEmailAndMobileAreMasked() {
        assertThat(Masking.secret("sk-abcdef3f9a")).isEqualTo("sk-****3f9a");
        assertThat(Masking.secret("")).isEmpty();
        assertThat(Masking.email("alice@example.com")).isEqualTo("a***@example.com");
        assertThat(Masking.mobile("13800138000")).isEqualTo("138****8000");
    }

    @Test
    void credentialMapIsMaskedFieldByField() {
        var masked = Masking.credentials(java.util.Map.of("appSecret", "abcdefgh1234"));
        assertThat(masked.get("appSecret")).isEqualTo("abc****1234");
    }

    @Test
    void codePatternsMatchContract() {
        assertThat(AdminCodes.isValidRoleCode("DEPT_MANAGER")).isTrue();
        assertThat(AdminCodes.isValidRoleCode("dept_manager")).isFalse();
        assertThat(AdminCodes.isValidPromptCode("meeting_summary_prompt")).isTrue();
        assertThat(AdminCodes.isValidPromptCode("MeetingSummary")).isFalse();
    }

    @Test
    void pageClampsToLastPageAndRejectsBadPageSize() {
        PageResult<Integer> page = AdminPage.of(List.of(1, 2, 3), PageQuery.of(9, 2));
        assertThat(page.getTotal()).isEqualTo(3);
        assertThat(page.getPageNum()).isEqualTo(2);
        assertThat(page.getList()).containsExactly(3);
        assertThatThrownBy(() -> AdminPage.of(List.of(1), PageQuery.of(1, 101)))
                .isInstanceOf(com.yushou.common.exception.BizException.class);
    }

    /** 旧飞书 JWT 的 "default" tenantId 属于无效令牌（A0202），不再误报 A0230 会话失效。 */
    @Test
    void legacyTenantIdIsInvalidToken() {
        assertThatThrownBy(() -> AdminAuthSupport.parseId("default", "tenantId"))
                .isInstanceOf(com.yushou.common.exception.BizException.class)
                .satisfies(e -> assertThat(((com.yushou.common.exception.BizException) e)
                        .getErrorCode()).isEqualTo("A0202"));
    }

    @Test
    void invalidIdReturnsA0402() {
        assertThatThrownBy(() -> AdminIds.require("not-a-number", "roleId"))
                .isInstanceOf(com.yushou.common.exception.BizException.class)
                .satisfies(e -> assertThat(((com.yushou.common.exception.BizException) e)
                        .getErrorCode()).isEqualTo("A0402"));
    }
}
