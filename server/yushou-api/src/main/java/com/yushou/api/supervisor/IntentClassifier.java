package com.yushou.api.supervisor;

/** 意图分类器：模型分类器与规则兜底分类器共用这一个入口。 */
public interface IntentClassifier {

    /**
     * 判定一句话属于哪个场景。
     *
     * @param content        用户文本，可能为空（纯附件消息）
     * @param hasAttachments 本次消息是否带附件
     * @return 判定结果；返回 null 表示本分类器不可用（由上层降级）
     */
    RouteDecision classify(String content, boolean hasAttachments);
}
