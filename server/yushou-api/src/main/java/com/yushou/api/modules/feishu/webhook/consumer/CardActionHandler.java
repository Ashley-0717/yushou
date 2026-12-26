package com.yushou.api.modules.feishu.webhook.consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.config.FeishuProperties;
import com.yushou.api.confirmation.dto.DecisionRequest;
import com.yushou.api.confirmation.service.ConfirmationService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.port.UserDirectoryPort.UserIdentity;
import com.yushou.api.modules.common.support.AuditOutcome;
import com.yushou.api.modules.feishu.webhook.FeishuWebhookResult;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.WebhookEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * 16.1 {@code card.action.trigger} 卡片回调处理：确认单决策 / 打开确认单。
 *
 * <p>支持 {@code action}：</p>
 * <ul>
 *   <li>{@code CONFIRM_APPROVE} / {@code CONFIRM_REJECT}：按 operator 的 open_id/user_id 映射平台用户，
 *       构造该用户 {@link UserPrincipal}（角色/权限实时查库、部门与会话版本取 app_user），临时写入
 *       {@link AuthContext} 后调用 13.11 等价入口 {@link ConfirmationService#decide}（带 version 乐观锁），
 *       返回 {@code {"toast":{"type":"success","content":"已确认，正在处理"}}}；</li>
 *   <li>{@code OPEN_CONFIRMATION}：返回 info toast，提示到御助手工作台查看确认详情（带跳转链接）；</li>
 *   <li>业务失败（未开通、过期、越权、版本冲突等）返回 warning / error toast，内容取对应 userTip；
 *       系统级异常向上抛出，由调用方标记 webhook_event FAILED 并进入重试。</li>
 * </ul>
 */
@Component
public class CardActionHandler {

    private static final Logger log = LoggerFactory.getLogger(CardActionHandler.class);

    static final String ACTION_APPROVE = "CONFIRM_APPROVE";
    static final String ACTION_REJECT = "CONFIRM_REJECT";
    static final String ACTION_OPEN = "OPEN_CONFIRMATION";

    static final String TOAST_SUCCESS = "success";
    static final String TOAST_INFO = "info";
    static final String TOAST_WARNING = "warning";
    static final String TOAST_ERROR = "error";

    static final String APPROVED_TEXT = "已确认，正在处理";
    static final String REJECTED_TEXT = "已拒绝";
    static final String UNPROVISIONED_TEXT = "你还未开通御助手账号，请联系管理员开通后再操作。";
    static final String INVALID_ACTION_TEXT = "无法识别的卡片操作，请到工作台处理。";
    static final String MISSING_PARAM_TEXT = "参数不完整，请到御助手工作台处理。";
    static final String ACCOUNT_UNAVAILABLE_TEXT = "当前账号不可用，请联系管理员。";
    static final String SYSTEM_ERROR_TEXT = ErrorCode.INTERNAL_ERROR.getUserTip();

    private final UserDirectoryPort userDirectoryPort;
    private final AppUserMapper appUserMapper;
    private final RoleMapper roleMapper;
    private final ConfirmationService confirmationService;
    private final FeishuProperties feishuProperties;
    private final AuditService auditService;

    public CardActionHandler(UserDirectoryPort userDirectoryPort,
                             AppUserMapper appUserMapper,
                             RoleMapper roleMapper,
                             ConfirmationService confirmationService,
                             FeishuProperties feishuProperties,
                             AuditService auditService) {
        this.userDirectoryPort = userDirectoryPort;
        this.appUserMapper = appUserMapper;
        this.roleMapper = roleMapper;
        this.confirmationService = confirmationService;
        this.feishuProperties = feishuProperties;
        this.auditService = auditService;
    }

    public CardActionResult handle(WebhookEvent event, JsonNode root) {
        JsonNode eventNode = root.path("event");
        JsonNode operator = eventNode.path("operator");
        String openId = operator.path("open_id").asText("");
        String feishuUserId = operator.path("user_id").asText("");
        JsonNode value = eventNode.path("action").path("value");
        String actionName = value.path("action").asText("");
        String confirmationId = value.path("confirmationId").asText("");
        Integer version = parseInteger(value.path("version"));

        CardAuditSubject subject = new CardAuditSubject(event, null, confirmationId, actionName);
        if (!StringUtils.hasText(actionName)) {
            return businessFailure(subject, TOAST_WARNING, MISSING_PARAM_TEXT,
                    AuditOutcome.failure("rejected", ErrorCode.PARAM_MISSING.getCode(), "action is missing"));
        }

        Optional<UserIdentity> identityOpt = userDirectoryPort.findByFeishuIdentity(openId, feishuUserId);
        if (identityOpt.isEmpty() || !StringUtils.hasText(identityOpt.get().userId())) {
            return businessFailure(subject, TOAST_WARNING, UNPROVISIONED_TEXT,
                    AuditOutcome.failure("rejected", ErrorCode.SESSION_EXPIRED.getCode(),
                            "operator not provisioned"));
        }
        UserIdentity identity = identityOpt.get();
        subject = subject.withIdentity(identity);

        if (ACTION_OPEN.equals(actionName)) {
            String content = "请在御助手工作台查看确认详情：" + confirmationUrl(confirmationId);
            audit(subject, AuditOutcome.success("opened"));
            return new CardActionResult(FeishuWebhookResult.toast(TOAST_INFO, content), true, "opened confirmation");
        }
        if (!ACTION_APPROVE.equals(actionName) && !ACTION_REJECT.equals(actionName)) {
            return businessFailure(subject, TOAST_WARNING, INVALID_ACTION_TEXT,
                    AuditOutcome.failure("rejected", ErrorCode.PARAM_INVALID.getCode(),
                            "unsupported action: " + actionName));
        }
        if (!StringUtils.hasText(confirmationId) || version == null || version < 0) {
            return businessFailure(subject, TOAST_WARNING, MISSING_PARAM_TEXT,
                    AuditOutcome.failure("rejected", ErrorCode.PARAM_MISSING.getCode(),
                            "confirmationId or version is missing/invalid"));
        }

        long tenantId;
        long userId;
        try {
            tenantId = Long.parseLong(identity.tenantId());
            userId = Long.parseLong(identity.userId());
        } catch (NumberFormatException e) {
            return businessFailure(subject, TOAST_ERROR, ACCOUNT_UNAVAILABLE_TEXT,
                    AuditOutcome.failure("rejected", ErrorCode.INTERNAL_ERROR.getCode(), "invalid identity ids"));
        }
        AppUser appUser = appUserMapper.selectById(userId);
        if (appUser == null || !"ACTIVE".equals(appUser.getStatus())
                || appUser.getTenantId() == null || appUser.getTenantId() != tenantId) {
            return businessFailure(subject, TOAST_ERROR, ACCOUNT_UNAVAILABLE_TEXT,
                    AuditOutcome.failure("rejected", ErrorCode.DATA_FORBIDDEN.getCode(), "user not active"));
        }

        UserPrincipal principal = buildPrincipal(identity, appUser, tenantId, userId);
        String decision = ACTION_APPROVE.equals(actionName) ? "APPROVE" : "REJECT";
        try {
            AuthContext.set(principal);
            confirmationService.decide(confirmationId, new DecisionRequest(decision, "", null, version));
            String content = ACTION_APPROVE.equals(actionName) ? APPROVED_TEXT : REJECTED_TEXT;
            audit(subject, AuditOutcome.success("decision=" + decision));
            return new CardActionResult(FeishuWebhookResult.toast(TOAST_SUCCESS, content), true,
                    "decision " + decision + " accepted");
        } catch (BizException e) {
            String toastType = toastTypeOf(e.getErrorCode());
            audit(subject, AuditOutcome.failure("decision=" + decision, e.getErrorCode(), e.getMessage()));
            return new CardActionResult(FeishuWebhookResult.toast(toastType, e.getUserTip()), false,
                    e.getErrorCode() + ":" + e.getMessage());
        } catch (RuntimeException e) {
            audit(subject, AuditOutcome.failure("decision=" + decision, ErrorCode.INTERNAL_ERROR.getCode(),
                    e.getClass().getSimpleName()));
            log.warn("feishu card action system error: eventId={}, action={}, error={}",
                    event.getEventId(), actionName, e.getClass().getSimpleName());
            throw e;
        } finally {
            AuthContext.clear();
        }
    }

    private UserPrincipal buildPrincipal(UserIdentity identity, AppUser appUser, long tenantId, long userId) {
        List<String> roleCodes = roleMapper.selectRoleCodes(tenantId, userId);
        List<String> permissionCodes = roleMapper.selectPermissionCodes(tenantId, userId);
        String name = StringUtils.hasText(identity.name()) ? identity.name()
                : (appUser.getName() == null ? "" : appUser.getName());
        String email = StringUtils.hasText(identity.email()) ? identity.email()
                : (appUser.getEmail() == null ? "" : appUser.getEmail());
        String deptId = appUser.getDeptId() == null ? "" : String.valueOf(appUser.getDeptId());
        int sessionVersion = appUser.getSessionVersion() == null ? 0 : appUser.getSessionVersion();
        return new UserPrincipal(identity.userId(), identity.tenantId(), deptId, name, email,
                new LinkedHashSet<>(roleCodes == null ? List.of() : roleCodes),
                new LinkedHashSet<>(permissionCodes == null ? List.of() : permissionCodes),
                sessionVersion);
    }

    private CardActionResult businessFailure(CardAuditSubject subject, String toastType, String content,
                                             AuditOutcome outcome) {
        audit(subject, outcome);
        return new CardActionResult(FeishuWebhookResult.toast(toastType, content), false,
                outcome.errorCode() + ":" + outcome.errorMessage());
    }

    private void audit(CardAuditSubject subject, AuditOutcome outcome) {
        try {
            UserIdentity identity = subject.identity();
            String tenantIdRaw = identity == null ? null : identity.tenantId();
            String userIdRaw = identity == null ? null : identity.userId();
            long tenantId = parseLong(tenantIdRaw);
            long userId = parseLong(userIdRaw);
            String resourceId = StringUtils.hasText(subject.confirmationId())
                    ? subject.confirmationId() : subject.event().getEventId();
            auditService.recordOutcome(null, tenantId, userId, "webhook.feishu.card_action", "CONFIRMATION",
                    resourceId, "action=" + subject.actionName() + "," + outcome.detail(),
                    outcome.success(), outcome.errorCode(), outcome.errorMessage(),
                    null, null, null);
        } catch (RuntimeException e) {
            log.warn("card action audit failed: {}", e.getClass().getSimpleName());
        }
    }

    /** 卡片回调审计主体：事件 + 操作人身份（未匹配时为空）+ 确认单 + 操作名。 */
    private record CardAuditSubject(WebhookEvent event, UserIdentity identity,
                                    String confirmationId, String actionName) {
        CardAuditSubject withIdentity(UserIdentity identity) {
            return new CardAuditSubject(event, identity, confirmationId, actionName);
        }
    }

    private String confirmationUrl(String confirmationId) {
        String base = feishuProperties.getWebBaseUrl();
        String normalized = base == null ? "" : base.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (!StringUtils.hasText(normalized)) {
            normalized = "http://localhost:5173";
        }
        return StringUtils.hasText(confirmationId)
                ? normalized + "/tasks?confirmationId=" + confirmationId
                : normalized + "/tasks";
    }

    private static String toastTypeOf(String errorCode) {
        ErrorCode code = ErrorCode.fromCode(errorCode);
        if (code == null) {
            return TOAST_ERROR;
        }
        return switch (code) {
            case STATE_CONFLICT, NOT_FOUND, PARAM_MISSING, PARAM_INVALID, PARAM_OUT_OF_RANGE -> TOAST_WARNING;
            default -> TOAST_ERROR;
        };
    }

    private static Integer parseInteger(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isIntegralNumber()) {
            return node.asInt();
        }
        if (node.isTextual()) {
            try {
                return Integer.parseInt(node.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static long parseLong(String raw) {
        if (!StringUtils.hasText(raw)) {
            return 0L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
