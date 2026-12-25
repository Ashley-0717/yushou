package com.yushou.api.modules.feishu.port;

import java.util.List;

/**
 * 飞书妙记端口（对应 16.2 的 feishu_minutes_get_transcript）：10.4 source=FEISHU_MINUTES 时获取转写产物。
 */
public interface FeishuMinutesPort {

    /** 按妙记 token 获取转写结果；失败抛出 FEISHU_API_ERROR / ASR_FAILED 语义的 BizException。 */
    Transcript getTranscript(String minutesToken);

    record Transcript(String transcriptId, String language, long durationMs, List<Paragraph> paragraphs) {
    }

    record Paragraph(String speaker, long startMs, long endMs, String text) {
    }
}
