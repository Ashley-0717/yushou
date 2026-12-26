package com.yushou.api.modules.feishu.webhook.consumer;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.modules.common.support.AuditOutcome;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.mapper.UserRoleMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.UserIdentity;
import com.yushou.model.entity.WebhookEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 16.1 通讯录变更事件处理（员工离职/转岗、部门变更等）。
 *
 * <p>处理策略（V1.0，与每日全量对账双保险）：</p>
 * <ul>
 *   <li>{@code contact.user.deleted_v3} / 旧版 {@code user_leave}：按 open_id（或 union_id）定位
 *       {@code user_identity} → {@code app_user} 置 {@code LEFT}、{@code session_version+1}、回收全部 {@code user_role}；</li>
 *   <li>{@code contact.user.updated_v3} / 旧版 {@code user_update}：{@code is_resigned=true} 按离职处理；
 *       {@code is_activated=false} 置 {@code DISABLED} 并递增会话版本；姓名变更同步 {@code app_user.name} 并递增会话版本；</li>
 *   <li>{@code contact.user.created_v3}：新员工不自动建档（开通走管理后台受控开通），仅记录审计摘要；</li>
 *   <li>部门事件（{@code contact.department.*}）：平台无飞书部门 ID 映射表，V1.0 记录日志并忽略。</li>
 * </ul>
 * <p>用户状态变更后会话版本递增，B1 会话校验会在下次请求时拒绝旧令牌（≤15 分钟生效）。</p>
 */
@Component
public class ContactChangeHandler {

    private static final Logger log = LoggerFactory.getLogger(ContactChangeHandler.class);

    private static final String PROVIDER_FEISHU = "FEISHU";

    private static final Set<String> USER_CREATED_EVENTS = Set.of("contact.user.created_v3", "user_add");
    private static final Set<String> USER_DELETED_EVENTS = Set.of("contact.user.deleted_v3", "user_leave");
    private static final Set<String> USER_UPDATED_EVENTS = Set.of("contact.user.updated_v3", "user_update");
    private static final Set<String> DEPARTMENT_EVENTS = Set.of(
            "contact.department.created_v3", "contact.department.updated_v3", "contact.department.deleted_v3");

    private final UserIdentityMapper userIdentityMapper;
    private final AppUserMapper appUserMapper;
    private final UserRoleMapper userRoleMapper;
    private final AuditService auditService;

    public ContactChangeHandler(UserIdentityMapper userIdentityMapper,
                                AppUserMapper appUserMapper,
                                UserRoleMapper userRoleMapper,
                                AuditService auditService) {
        this.userIdentityMapper = userIdentityMapper;
        this.appUserMapper = appUserMapper;
        this.userRoleMapper = userRoleMapper;
        this.auditService = auditService;
    }

    public boolean supports(String eventType) {
        return eventType != null && (USER_CREATED_EVENTS.contains(eventType) || USER_DELETED_EVENTS.contains(eventType)
                || USER_UPDATED_EVENTS.contains(eventType) || DEPARTMENT_EVENTS.contains(eventType));
    }

    public WebhookHandleResult handle(WebhookEvent event, JsonNode root) {
        String eventType = event.getEventType();
        if (DEPARTMENT_EVENTS.contains(eventType)) {
            log.info("feishu department event ignored (no dept mapping in v1.0): eventId={}, eventType={}",
                    event.getEventId(), eventType);
            audit(event, null, AuditOutcome.success("department event ignored"));
            return WebhookHandleResult.ignored("department event ignored (no mapping table)");
        }
        JsonNode eventNode = root.path("event");
        String openId = firstText(eventNode.path("object").path("open_id"),
                eventNode.path("user").path("open_id"), eventNode.path("open_id"));
        String unionId = firstText(eventNode.path("object").path("union_id"),
                eventNode.path("user").path("union_id"), eventNode.path("union_id"));
        if (!StringUtils.hasText(openId) && !StringUtils.hasText(unionId)) {
            return WebhookHandleResult.ignored("contact event without open_id/union_id");
        }

        List<UserIdentity> identities = findIdentities(openId, unionId);
        if (identities.isEmpty()) {
            audit(event, null, AuditOutcome.success("identity not bound"));
            return WebhookHandleResult.ignored("identity not bound to platform user");
        }

        if (USER_CREATED_EVENTS.contains(eventType)) {
            audit(event, identities.get(0),
                    AuditOutcome.success("user created event ignored (provisioning is admin-controlled)"));
            return WebhookHandleResult.ignored("user created event ignored");
        }

        String name = firstText(eventNode.path("object").path("name"),
                eventNode.path("user").path("name"), eventNode.path("name"));
        JsonNode status = eventNode.path("object").path("status");
        boolean resigned = status.path("is_resigned").asBoolean(false)
                || USER_DELETED_EVENTS.contains(eventType);
        boolean deactivated = !status.path("is_activated").asBoolean(true) && !status.path("is_activated").isMissingNode();

        int changed = 0;
        boolean applied = false;
        String action = "no change";
        for (UserIdentity identity : identities) {
            AppUser user = appUserMapper.selectById(identity.getUserId());
            if (user == null || identity.getTenantId() == null || user.getTenantId() == null
                    || !identity.getTenantId().equals(user.getTenantId())) {
                continue;
            }
            if (event.getTenantId() == null) {
                event.setTenantId(identity.getTenantId());
            }
            if (resigned) {
                changed += markLeft(identity, user);
                applied = true;
                action = "marked LEFT and revoked roles";
            } else if (deactivated) {
                changed += markDisabled(identity, user);
                applied = true;
                action = "marked DISABLED";
            } else if (USER_UPDATED_EVENTS.contains(eventType) && StringUtils.hasText(name)
                    && !name.trim().equals(user.getName())) {
                changed += appUserMapper.updateNameAndBumpSession(identity.getTenantId(), identity.getUserId(),
                        name.trim());
                applied = true;
                action = "name updated and session bumped";
            }
        }
        audit(event, identities.get(0), AuditOutcome.success(action + ", affected=" + changed));
        if (!applied && USER_UPDATED_EVENTS.contains(eventType)) {
            return WebhookHandleResult.ignored("contact event produced no change");
        }
        return WebhookHandleResult.processed(action + ", affected=" + changed);
    }

    private List<UserIdentity> findIdentities(String openId, String unionId) {
        List<UserIdentity> result = new ArrayList<>();
        if (StringUtils.hasText(openId)) {
            List<UserIdentity> byOpen = userIdentityMapper.selectList(Wrappers.<UserIdentity>lambdaQuery()
                    .eq(UserIdentity::getProvider, PROVIDER_FEISHU)
                    .eq(UserIdentity::getOpenId, openId.trim()));
            if (byOpen != null) {
                result.addAll(byOpen);
            }
        }
        if (result.isEmpty() && StringUtils.hasText(unionId)) {
            List<UserIdentity> byUnion = userIdentityMapper.selectList(Wrappers.<UserIdentity>lambdaQuery()
                    .eq(UserIdentity::getProvider, PROVIDER_FEISHU)
                    .eq(UserIdentity::getUnionId, unionId.trim()));
            if (byUnion != null) {
                result.addAll(byUnion);
            }
        }
        return result;
    }

    private int markLeft(UserIdentity identity, AppUser user) {
        int updated = 0;
        if (!"LEFT".equals(user.getStatus())) {
            updated = appUserMapper.updateStatusAndBumpSession(identity.getTenantId(), identity.getUserId(), "LEFT");
        }
        userRoleMapper.delete(Wrappers.<com.yushou.model.entity.UserRole>lambdaQuery()
                .eq(com.yushou.model.entity.UserRole::getTenantId, identity.getTenantId())
                .eq(com.yushou.model.entity.UserRole::getUserId, identity.getUserId()));
        return updated;
    }

    private int markDisabled(UserIdentity identity, AppUser user) {
        if ("DISABLED".equals(user.getStatus()) || "LEFT".equals(user.getStatus())) {
            return 0;
        }
        return appUserMapper.updateStatusAndBumpSession(identity.getTenantId(), identity.getUserId(), "DISABLED");
    }

    private void audit(WebhookEvent event, UserIdentity identity, AuditOutcome outcome) {
        try {
            long tenantId = identity == null || identity.getTenantId() == null ? 0L : identity.getTenantId();
            long userId = identity == null || identity.getUserId() == null ? 0L : identity.getUserId();
            auditService.recordOutcome(null, tenantId, userId, "webhook.feishu." + event.getEventType(),
                    "WEBHOOK_EVENT", event.getEventId(), outcome.detail(), outcome.success(),
                    outcome.errorCode(), outcome.errorMessage(), null, null, null);
        } catch (RuntimeException e) {
            log.warn("contact event audit failed: {}", e.getClass().getSimpleName());
        }
    }

    private static String firstText(JsonNode... nodes) {
        for (JsonNode node : nodes) {
            if (node != null && node.isTextual() && StringUtils.hasText(node.asText())) {
                return node.asText();
            }
        }
        return "";
    }
}
