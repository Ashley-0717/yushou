package com.yushou.api.modules.feishu.webhook;

import org.springframework.http.HttpStatus;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 16.1 飞书回调处理结果：HTTP 状态 + 直接输出给飞书的 JSON 体（不套统一响应信封）。
 */
public record FeishuWebhookResult(HttpStatus status, Map<String, Object> body) {

    /** 事件已受理/重复事件/未知事件统一应答：HTTP 200 {@code {"code":0,"msg":"success"}}。 */
    public static FeishuWebhookResult success() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("msg", "success");
        return new FeishuWebhookResult(HttpStatus.OK, Collections.unmodifiableMap(body));
    }

    /** url_verification 应答：HTTP 200 {@code {"challenge":"..."}}。 */
    public static FeishuWebhookResult challenge(String challenge) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("challenge", challenge);
        return new FeishuWebhookResult(HttpStatus.OK, Collections.unmodifiableMap(body));
    }

    /**
     * 16.1 卡片回调同步应答：HTTP 200 {@code {"toast":{"type":"success|info|warning|error","content":"..."}}}。
     *
     * @param type    toast 类型：success / info / warning / error
     * @param content 提示文案（使用对应 userTip 或结果说明）
     */
    public static FeishuWebhookResult toast(String type, String content) {
        Map<String, Object> toast = new LinkedHashMap<>();
        toast.put("type", type);
        toast.put("content", content == null ? "" : content);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("toast", toast);
        return new FeishuWebhookResult(HttpStatus.OK, Collections.unmodifiableMap(body));
    }

    /** 拒绝应答：非统一信封，{@code {"code":<httpStatus>,"msg":"<reason>"}}。 */
    public static FeishuWebhookResult reject(HttpStatus status, String msg) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", status.value());
        body.put("msg", msg);
        return new FeishuWebhookResult(status, Collections.unmodifiableMap(body));
    }
}
