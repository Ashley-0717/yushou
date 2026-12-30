package com.yushou.api.safety;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;

/**
 * B5 内容安全输入拦截异常（errorCode=A0402，userTip 固定为可展示给用户的合规提示）。
 *
 * <p>调用方降级逻辑（意图分类器、知识问答生成器等）必须识别并透传本异常，
 * 不得当作普通模型故障吞掉，否则对话页看不到合规提示。</p>
 */
public class ContentSafetyBlockedException extends BizException {

    /** 面向用户的固定提示，与验收口径一致。 */
    public static final String USER_TIP = "内容包含不合规信息，请修改后重试。";

    public ContentSafetyBlockedException(String errorMessage) {
        super(ErrorCode.PARAM_INVALID.getCode(), errorMessage, USER_TIP,
                ErrorCode.PARAM_INVALID.getHttpStatus());
    }
}
