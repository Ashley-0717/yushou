package com.yushou.api.modules.feishu.adapter;

import com.yushou.api.modules.feishu.port.FeishuMinutesPort.Paragraph;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort.Transcript;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 6.1 妙记真实适配器单测：{@code file_format=txt} 转写文本解析（段落/时间/说话人/多行正文）、时长取元数据与兜底、
 * 空 token 校验与错误映射。
 */
class RealFeishuMinutesPortTest {

    private static final String TRANSCRIPT_TXT = "2026-12-25 21:08\n"
            + "\n"
            + "关键词:\n"
            + "并行、框架、重构\n"
            + "\n"
            + "说话人 1 00:00:01.5\n"
            + "第一段讨论季度目标\n"
            + "\n"
            + "说话人 2 00:02:20.010\n"
            + "确认待办分工\n"
            + "第二行补充\n"
            + "\n";

    @Test
    void getTranscriptParsesTxtParagraphsSpeakersAndTimestamps() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if (req.path().endsWith("/minutes_token_1/transcript")) {
                return FeishuStubServer.Response.ok(TRANSCRIPT_TXT);
            }
            if (req.path().endsWith("/minutes_token_1")) {
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"minute\":{\"duration\":\"821499\"}}}");
            }
            return null;
        })) {
            RealFeishuMinutesPort port = new RealFeishuMinutesPort(stub.newClient());

            Transcript transcript = port.getTranscript("minutes_token_1");

            assertThat(transcript.transcriptId()).isEqualTo("minutes_token_1");
            assertThat(transcript.language()).isEqualTo("zh");
            assertThat(transcript.durationMs()).isEqualTo(821499L);
            assertThat(transcript.paragraphs()).containsExactly(
                    new Paragraph("说话人 1", 1500L, 140010L, "第一段讨论季度目标"),
                    new Paragraph("说话人 2", 140010L, 821499L, "确认待办分工\n第二行补充"));
            FeishuStubServer.Request request = stub.requests().stream()
                    .filter(r -> r.path().endsWith("/transcript")).findFirst().orElseThrow();
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.query()).contains("need_speaker=true")
                    .contains("need_timestamp=true")
                    .contains("file_format=txt");
        }
    }

    @Test
    void getTranscriptSupportsTimestampOnlyHeadersAndFallsBackWhenMetadataUnavailable() throws Exception {
        String text = "00:00:01.590\n"
                + "你好\n"
                + "\n"
                + "00:00:05.000\n"
                + "世界\n";
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if (req.path().endsWith("/mt_2/transcript")) {
                return FeishuStubServer.Response.ok(text);
            }
            return new FeishuStubServer.Response(404, "{\"code\":2091002,\"msg\":\"resource not found\"}");
        })) {
            RealFeishuMinutesPort port = new RealFeishuMinutesPort(stub.newClient());

            Transcript transcript = port.getTranscript("mt_2");

            assertThat(transcript.durationMs()).isEqualTo(5000L);
            assertThat(transcript.paragraphs()).containsExactly(
                    new Paragraph("", 1590L, 5000L, "你好"),
                    new Paragraph("", 5000L, 5000L, "世界"));
        }
    }

    @Test
    void mapsFeishuErrorEnvelopeToC0201AndRejectsBlankToken() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":99991679,\"msg\":\"permission denied\"}"))) {
            RealFeishuMinutesPort port = new RealFeishuMinutesPort(stub.newClient());

            assertThatThrownBy(() -> port.getTranscript("missing"))
                    .isInstanceOf(BizException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());
            assertThatThrownBy(() -> port.getTranscript(" "))
                    .isInstanceOf(BizException.class);
        }
    }
}
