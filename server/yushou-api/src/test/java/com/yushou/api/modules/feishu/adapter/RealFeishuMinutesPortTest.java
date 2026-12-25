package com.yushou.api.modules.feishu.adapter;

import com.yushou.api.modules.feishu.port.FeishuMinutesPort.Paragraph;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort.Transcript;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 6.1 妙记真实适配器单测：转写响应解析（段落/时间/说话人）、duration 兜底、空 token 校验与错误映射。
 */
class RealFeishuMinutesPortTest {

    @Test
    void getTranscriptParsesParagraphsFromDataAndFallsBackToTranscriptId() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if (req.path().endsWith("/minutes_token_1/transcript")) {
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"language\":\"zh\",\"duration_ms\":60000,"
                        + "\"paragraphs\":["
                        + "{\"speaker\":\"说话人1\",\"start_ms\":0,\"end_ms\":30000,\"text\":\"讨论季度目标\"},"
                        + "{\"speaker_name\":\"张三\",\"start_time\":\"30000\",\"end_time\":\"60000\",\"content\":\"确认待办分工\"}]}}");
            }
            return null;
        })) {
            RealFeishuMinutesPort port = new RealFeishuMinutesPort(stub.newClient());

            Transcript transcript = port.getTranscript("minutes_token_1");

            assertThat(transcript.transcriptId()).isEqualTo("minutes_token_1");
            assertThat(transcript.language()).isEqualTo("zh");
            assertThat(transcript.durationMs()).isEqualTo(60000L);
            assertThat(transcript.paragraphs()).containsExactly(
                    new Paragraph("说话人1", 0L, 30000L, "讨论季度目标"),
                    new Paragraph("张三", 30000L, 60000L, "确认待办分工"));
            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.path()).isEqualTo("/open-apis/minutes/v1/minutes/minutes_token_1/transcript");
        }
    }

    @Test
    void getTranscriptSupportsNestedTranscriptObjectAndDurationFallback() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"transcript\":{\"transcript_id\":\"tr_9\","
                        + "\"language\":\"en\",\"sentences\":[{\"speaker\":\"A\",\"startMs\":1000,"
                        + "\"endMs\":4500,\"text\":\"hello\"}]}}}"))) {
            RealFeishuMinutesPort port = new RealFeishuMinutesPort(stub.newClient());

            Transcript transcript = port.getTranscript("mt_2");

            assertThat(transcript.transcriptId()).isEqualTo("tr_9");
            assertThat(transcript.language()).isEqualTo("en");
            assertThat(transcript.durationMs()).isEqualTo(4500L);
            assertThat(transcript.paragraphs()).containsExactly(new Paragraph("A", 1000L, 4500L, "hello"));
        }
    }

    @Test
    void mapsFeishuErrorToC0201AndRejectsBlankToken() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":99991679,\"msg\":\"minutes not found\"}"))) {
            RealFeishuMinutesPort port = new RealFeishuMinutesPort(stub.newClient());

            assertThatThrownBy(() -> port.getTranscript("missing"))
                    .isInstanceOf(BizException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());
            assertThatThrownBy(() -> port.getTranscript(" "))
                    .isInstanceOf(BizException.class);
        }
    }
}
