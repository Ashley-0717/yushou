package com.yushou.api.llm.listener;

import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.common.exception.BizException;

/**
 * Qwen 流式调用监听器。
 * 保证：同一轮调用只会以 onComplete 或 onError 之一结束；若已输出过 onDelta 后失败，不会再自动重试/切换模型。
 */
public interface QwenStreamListener {

    /** 收到一个增量文本片段 */
    void onDelta(String delta);

    /** 流正常结束，携带完整回复、实际模型与用量 */
    void onComplete(QwenChatResult result);

    /** 调用失败，error 为已按接口文档映射的错误码、错误信息与用户提示 */
    void onError(BizException error);
}
