package com.yushou.api.llm.service;

import com.yushou.api.llm.listener.QwenStreamListener;
import com.yushou.api.llm.model.QwenChatResult;

import java.util.List;
import java.util.Map;

/**
 * Qwen（DashScope OpenAI 兼容模式）模型网关。
 *
 * <p>职责：
 * <ul>
 *   <li>统一封装对话模型调用（同步 / SSE 流式），业务侧不直接依赖供应商 SDK；</li>
 *   <li>校验输入与密钥配置，密钥只出现在请求头，绝不进入日志或响应；</li>
 *   <li>对 429/5xx/超时/网络异常做有限次指数退避重试，重试耗尽后可按配置切换备用模型；</li>
 *   <li>按模型维度熔断，避免下游持续故障时被反复打满；</li>
 *   <li>把上游错误映射为接口文档定义的 C0101/C0102 错误码与安全的 userTip；</li>
 *   <li>解析 token 用量并输出不含提示词/回复正文的结构化日志，供后续租户计费接入。</li>
 * </ul>
 *
 * <p>流式调用在已经向用户输出增量后不会再自动重试或切换模型，避免内容重复或拼接错乱。
 */
public interface QwenService {

    String USER_TIP_UNAVAILABLE = "模型服务繁忙，已为你保留内容，请稍后重试。";
    String USER_TIP_ABNORMAL = "生成结果异常，请重试。";

    /** 同步对话：返回完整回复、实际模型、用量与耗时。 */
    QwenChatResult chat(List<Map<String, Object>> messages);

    /**
     * 流式对话：逐增量回调，结束时回调完整汇总；失败时回调映射后的业务异常。
     * 本方法不抛出业务异常（校验/配置错误也通过 onError 返回），并保证只触发一次终态回调。
     */
    void stream(List<Map<String, Object>> messages, QwenStreamListener listener);
}
