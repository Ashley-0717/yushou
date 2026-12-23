package com.yushou.common.api;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorCodeTest {

    @Test
    void allCodesAreFiveCharsAndUnique() {
        long unique = Arrays.stream(ErrorCode.values()).map(ErrorCode::getCode).distinct().count();
        assertThat(unique).isEqualTo(ErrorCode.values().length);
        for (ErrorCode code : ErrorCode.values()) {
            assertThat(code.getCode()).hasSize(5);
            assertThat(code.getUserTip()).isNotNull();
            assertThat(code.getHttpStatus()).isNotNull();
        }
    }

    @Test
    void successAndKnownCodes() {
        assertThat(ErrorCode.SUCCESS.getCode()).isEqualTo("00000");
        assertThat(ErrorCode.SUCCESS.getHttpStatus().value()).isEqualTo(200);
        assertThat(ErrorCode.SUCCESS.getUserTip()).isEmpty();
        assertThat(ErrorCode.fromCode("A0401")).isEqualTo(ErrorCode.PARAM_MISSING);
        assertThat(ErrorCode.fromCode("C0101")).isEqualTo(ErrorCode.MODEL_UNAVAILABLE);
        assertThat(ErrorCode.fromCode("X9999")).isNull();
        assertThat(new HashSet<>(Arrays.asList(ErrorCode.values())).size()).isEqualTo(ErrorCode.values().length);
    }
}
