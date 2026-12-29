package com.yushou.api.conversation.channel;

import com.yushou.api.conversation.dto.ChannelBindingView;
import com.yushou.api.conversation.event.ConversationAnswerFinishedEvent;
import com.yushou.api.conversation.service.ConversationChannelService;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendTextCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 问答终态 → 飞书文本回复（C1a）：仅处理 FEISHU_IM 绑定且归属用户的 COMPLETED / FAILED 事件。
 *
 * <p>幂等：幂等键 {@code reply-<assistantMessageId>} 由 {@code RealFeishuImPort} 映射为飞书 uuid，
 * 同一条助手消息重复触发不会重复发送。CANCELLED 不发布事件，因此飞书侧停止生成无终态回复。</p>
 *
 * <p>任何异常（查库/飞书 API）只记 WARN，绝不影响回答主流程（事件在回答线程内同步派发）。</p>
 */
@Component
public class FeishuConversationReplyListener {

    private static final Logger log = LoggerFactory.getLogger(FeishuConversationReplyListener.class);
    private static final String CHANNEL_FEISHU_IM = "FEISHU_IM";
    private static final int MAX_REPLY_CHARS = 4000;
    private static final String DEFAULT_FAILED_TIP = "回答生成失败，请稍后重试。";

    private final ConversationChannelService channelService;
    private final FeishuImPort feishuImPort;

    public FeishuConversationReplyListener(ConversationChannelService channelService, FeishuImPort feishuImPort) {
        this.channelService = channelService;
        this.feishuImPort = feishuImPort;
    }

    @EventListener
    public void onAnswerFinished(ConversationAnswerFinishedEvent event) {
        if (event == null) {
            return;
        }
        String status = event.status() == null ? "" : event.status();
        if (!"COMPLETED".equals(status) && !"FAILED".equals(status)) {
            return;
        }
        try {
            Optional<ChannelBindingView> bindingOpt = channelService.findBinding(event.tenantId(), event.conversationId());
            if (bindingOpt.isEmpty()) {
                return;
            }
            ChannelBindingView binding = bindingOpt.get();
            if (!CHANNEL_FEISHU_IM.equals(binding.channel())) {
                return;
            }
            if (binding.userId() != event.userId()) {
                return;
            }
            if (!StringUtils.hasText(binding.externalChatId())) {
                return;
            }
            String text = buildReplyText(event);
            if (!StringUtils.hasText(text)) {
                return;
            }
            feishuImPort.sendText(new SendTextCommand("chat_id", binding.externalChatId(), text,
                    "reply-" + event.assistantMessageId()));
        } catch (Exception e) {
            log.warn("feishu conversation reply failed, messageId={}", event.assistantMessageId(), e);
        }
    }

    /**
     * 组装回复文本（包级可见，便于单测）：
     * COMPLETED = 正文 + 「参考来源：\n1. 《文档名》第 N 页」；FAILED = 正文(可空) + 失败提示（userTip）；
     * 统一截断到 4000 字（高代理位保护，截断补「…」）。
     */
    static String buildReplyText(ConversationAnswerFinishedEvent event) {
        String content = event.content() == null ? "" : event.content().trim();
        String text;
        if ("COMPLETED".equals(event.status())) {
            // A3 大模型回答正文已自带「参考来源」块，避免飞书回复重复拼接
            text = content.contains("参考来源") ? content : appendCitations(content, event.citations());
        } else {
            String tip = StringUtils.hasText(event.userTip()) ? event.userTip().trim() : DEFAULT_FAILED_TIP;
            text = StringUtils.hasText(content) ? content + "\n\n" + tip : tip;
        }
        if (!StringUtils.hasText(text)) {
            return "";
        }
        if (text.length() <= MAX_REPLY_CHARS) {
            return text;
        }
        int end = MAX_REPLY_CHARS;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end++;
        }
        return text.substring(0, end) + "…";
    }

    private static String appendCitations(String content, List<Map<String, Object>> citations) {
        if (citations == null || citations.isEmpty()) {
            return content;
        }
        StringBuilder sb = new StringBuilder(content);
        int count = 0;
        for (Map<String, Object> citation : citations) {
            if (citation == null) {
                continue;
            }
            Object nameRaw = citation.get("documentName");
            String name = nameRaw == null || String.valueOf(nameRaw).isBlank()
                    ? "未知文档" : String.valueOf(nameRaw).trim();
            Object pageRaw = citation.get("pageNo");
            String page = pageRaw == null ? "" : String.valueOf(pageRaw).trim();
            if ("null".equalsIgnoreCase(page)) {
                page = "";
            }
            count++;
            if (count == 1) {
                sb.append(StringUtils.hasText(content) ? "\n\n参考来源：" : "参考来源：");
            }
            sb.append("\n").append(count).append(". 《").append(name).append("》");
            if (!page.isEmpty()) {
                sb.append("第 ").append(page).append(" 页");
            }
        }
        return sb.toString();
    }
}
