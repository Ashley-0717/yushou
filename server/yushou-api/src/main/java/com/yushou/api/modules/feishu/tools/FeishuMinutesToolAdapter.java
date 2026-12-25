package com.yushou.api.modules.feishu.tools;

import com.yushou.api.modules.feishu.port.FeishuMinutesPort;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 16.2 妙记读工具 feishu_minutes_get_transcript（V1.1 网关暴露；10.4 已由端口直接支撑）。 */
@Component
public class FeishuMinutesToolAdapter implements FeishuToolAdapter {

    private static final String GET_TRANSCRIPT = "feishu_minutes_get_transcript";

    private final FeishuMinutesPort minutesPort;

    public FeishuMinutesToolAdapter(FeishuMinutesPort minutesPort) {
        this.minutesPort = minutesPort;
    }

    @Override
    public Set<String> names() {
        return Set.of(GET_TRANSCRIPT);
    }

    @Override
    public FeishuToolResult invoke(String toolName, Map<String, Object> arguments, FeishuToolContext context) {
        String token = FeishuToolArgs.tokenOrUrl(arguments, "minutesToken", "minutesUrl");
        FeishuMinutesPort.Transcript transcript = minutesPort.getTranscript(token);
        List<Map<String, Object>> paragraphs = new ArrayList<>();
        if (transcript.paragraphs() != null) {
            for (FeishuMinutesPort.Paragraph p : transcript.paragraphs()) {
                paragraphs.add(FeishuToolArgs.data("speaker", p.speaker(), "startMs", p.startMs(),
                        "endMs", p.endMs(), "text", p.text()));
            }
        }
        return FeishuToolResult.ok(FeishuToolArgs.data(
                "transcriptId", transcript.transcriptId(), "language", transcript.language(),
                "durationMs", transcript.durationMs(), "paragraphs", paragraphs));
    }
}
