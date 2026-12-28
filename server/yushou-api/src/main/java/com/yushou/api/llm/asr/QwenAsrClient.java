package com.yushou.api.llm.asr;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * 非实时语音识别客户端：提交公网可访问的音频文件地址，异步轮询直到转写完成并返回结构化结果。
 *
 * <p>实现类：{@link DashScopeQwenAsrClient}（阿里云百炼 Qwen-Audio-ASR Filetrans，复用 Qwen API Key）。</p>
 */
public interface QwenAsrClient {

    /**
     * 转写一个公网可访问的音频文件（阻塞等待，适合在任务线程中调用）。
     *
     * @param fileUrl  公网可访问的音频 URL（http/https）
     * @param language 语言：auto / zh / en
     * @param hotWords 热词（可为空）
     * @param onProgress 进度回调（0~100），可为 null
     * @return 转写结果（分段句子带时间戳与说话人标识）
     */
    AsrTranscript transcribe(String fileUrl, String language, List<String> hotWords, IntConsumer onProgress);

    /** 转写结果；text 为整段文本，sentences 为分段句子（可能为空，此时可退回 text）。 */
    record AsrTranscript(String text, List<AsrSentence> sentences, long durationMs) {
    }

    /** 单句转写结果；speakerId 为空表示模型未返回说话人分离信息。 */
    record AsrSentence(long beginMs, long endMs, String text, String speakerId) {
    }
}
