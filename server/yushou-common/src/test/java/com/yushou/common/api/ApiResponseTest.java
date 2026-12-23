package com.yushou.common.api;

import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApiResponseTest {

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    @Test
    void okUsesCurrentTraceId() {
        TraceContext.set("0123456789abcdef0123456789abcdef");
        ApiResponse<Map<String, String>> response = ApiResponse.ok(Map.of("k", "v"));
        assertThat(response.getErrorCode()).isEqualTo("00000");
        assertThat(response.getErrorMessage()).isEqualTo("success");
        assertThat(response.getUserTip()).isEmpty();
        assertThat(response.getTraceId()).isEqualTo("0123456789abcdef0123456789abcdef");
        assertThat(response.getData()).containsEntry("k", "v");
    }

    @Test
    void generatedTraceIdIs32HexWhenNoContext() {
        ApiResponse<Void> response = ApiResponse.ok();
        assertThat(response.getTraceId()).matches("[0-9a-f]{32}");
        assertThat(response.getData()).isNull();
    }

    @Test
    void failWithErrorCodeUsesDefaultMessageAndUserTip() {
        ApiResponse<Void> response = ApiResponse.fail(ErrorCode.NOT_FOUND);
        assertThat(response.getErrorCode()).isEqualTo("A0420");
        assertThat(response.getErrorMessage()).isEqualTo(ErrorCode.NOT_FOUND.getDefaultMessage());
        assertThat(response.getUserTip()).isEqualTo("你要找的内容不存在或已被删除。");
        assertThat(response.getTraceId()).matches("[0-9a-f]{32}");
    }

    @Test
    void failWithCustomMessageAndUserTip() {
        ApiResponse<Void> response = ApiResponse.fail(ErrorCode.FORBIDDEN, "missing permission: kb:manage",
                "你没有该知识库的访问权限。");
        assertThat(response.getErrorCode()).isEqualTo("A0301");
        assertThat(response.getErrorMessage()).isEqualTo("missing permission: kb:manage");
        assertThat(response.getUserTip()).isEqualTo("你没有该知识库的访问权限。");
    }

    @Test
    void bizExceptionFromErrorCodeCarriesHttpStatusAndTip() {
        BizException e = BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "pageSize too large");
        assertThat(e.getErrorCode()).isEqualTo("A0403");
        assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(e.getUserTip()).isEqualTo("参数超出允许范围。");
        assertThat(e.getMessage()).isEqualTo("pageSize too large");

        assertThat(BizException.notFound("kb missing").getErrorCode()).isEqualTo("A0420");
        assertThat(BizException.forbidden("denied").getUserTip()).isEqualTo("你的账号没有该功能的使用权限。");
        assertThat(BizException.conflict("version mismatch").getHttpStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(BizException.unauthorized("no token").getHttpStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThatThrownBy(() -> BizException.of(null, "x")).isInstanceOf(NullPointerException.class);
    }
}
