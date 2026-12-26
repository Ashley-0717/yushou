package com.yushou.api.modules.feishu.webhook.consumer;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.modules.common.support.AuditOutcome;
import com.yushou.api.modules.feishu.port.FeishuContactPort;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.mapper.UserRoleMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.UserIdentity;
import com.yushou.model.entity.UserRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 16.1 通讯录每日全量对账（与通讯录变更事件双保险；Q7：不用 ShedLock，改用 Redis 锁）。
 *
 * <p>每日定时（默认 02:30 Asia/Shanghai）执行：</p>
 * <ol>
 *   <li>Redis {@code SET NX EX} 获取锁 {@code yushou:feishu:contact:reconcile:lock}（TTL 30 分钟），拿不到锁直接跳过；</li>
 *   <li>调 {@link FeishuContactPort#listDepartmentUsers(String, int)} 拉取通讯录成员，按 open_id 建索引；</li>
 *   <li>遍历已绑定 FEISHU 身份的 ACTIVE 用户：通讯录中状态为 RESIGNED/LEFT → 置 {@code LEFT}、递增
 *       {@code session_version}、回收全部角色；INACTIVE/DISABLED → 置 {@code DISABLED} 并递增会话版本；</li>
 *   <li>通讯录列表中找不到的用户不改状态（端口单页/权限受限时避免误判离职），仅计入 missing 摘要；</li>
 *   <li>结果摘要写审计 {@code audit_log}（action=feishu.contact.reconcile）。</li>
 * </ol>
 */
@Component
public class FeishuContactReconcileJob {

    private static final Logger log = LoggerFactory.getLogger(FeishuContactReconcileJob.class);

    /** 对账锁键名（Redis SET NX EX）。 */
    public static final String LOCK_KEY = "yushou:feishu:contact:reconcile:lock";

    private static final String PROVIDER_FEISHU = "FEISHU";
    private static final String ROOT_DEPT_ID = "0";
    private static final int PAGE_SIZE = 50;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Duration LOCK_TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redisTemplate;
    private final FeishuContactPort feishuContactPort;
    private final UserIdentityMapper userIdentityMapper;
    private final AppUserMapper appUserMapper;
    private final UserRoleMapper userRoleMapper;
    private final AuditService auditService;
    private final String instanceId;

    public FeishuContactReconcileJob(StringRedisTemplate redisTemplate,
                                     FeishuContactPort feishuContactPort,
                                     UserIdentityMapper userIdentityMapper,
                                     AppUserMapper appUserMapper,
                                     UserRoleMapper userRoleMapper,
                                     AuditService auditService) {
        this.redisTemplate = redisTemplate;
        this.feishuContactPort = feishuContactPort;
        this.userIdentityMapper = userIdentityMapper;
        this.appUserMapper = appUserMapper;
        this.userRoleMapper = userRoleMapper;
        this.auditService = auditService;
        this.instanceId = String.valueOf(com.yushou.api.util.SnowflakeIdGenerator.nextId());
    }

    @Scheduled(cron = "${yushou.feishu.contact-reconcile-cron:0 30 2 * * *}")
    public void reconcile() {
        if (!acquireLock()) {
            log.info("feishu contact reconcile skipped: lock held by another instance");
            return;
        }
        try {
            doReconcile();
        } catch (RuntimeException e) {
            log.warn("feishu contact reconcile failed: {}", e.getClass().getSimpleName());
            audit(0L, AuditOutcome.failure("reconcile failed: " + e.getClass().getSimpleName(),
                    "C0201", e.getMessage()));
        } finally {
            releaseLock();
        }
    }

    private void doReconcile() {
        List<FeishuContactPort.ContactUser> contacts;
        try {
            contacts = feishuContactPort.listDepartmentUsers(ROOT_DEPT_ID, PAGE_SIZE);
        } catch (RuntimeException e) {
            log.warn("feishu contact reconcile list failed: {}", e.getClass().getSimpleName());
            audit(0L, AuditOutcome.failure("contact list failed: " + e.getClass().getSimpleName(),
                    "C0201", e.getMessage()));
            return;
        }
        if (contacts == null || contacts.isEmpty()) {
            audit(0L, AuditOutcome.success("contact list empty, nothing to reconcile"));
            return;
        }
        Map<String, FeishuContactPort.ContactUser> byOpenId = new HashMap<>();
        for (FeishuContactPort.ContactUser contact : contacts) {
            if (contact != null && StringUtils.hasText(contact.openId())) {
                byOpenId.put(contact.openId().trim(), contact);
            }
        }

        List<UserIdentity> identities = userIdentityMapper.selectList(Wrappers.<UserIdentity>lambdaQuery()
                .eq(UserIdentity::getProvider, PROVIDER_FEISHU));
        int checked = 0;
        int left = 0;
        int disabled = 0;
        int missing = 0;
        if (identities != null) {
            for (UserIdentity identity : identities) {
                if (identity == null || identity.getUserId() == null || identity.getTenantId() == null) {
                    continue;
                }
                AppUser user = appUserMapper.selectById(identity.getUserId());
                if (user == null || !"ACTIVE".equals(user.getStatus())
                        || user.getTenantId() == null || !user.getTenantId().equals(identity.getTenantId())) {
                    continue;
                }
                checked++;
                FeishuContactPort.ContactUser contact = byOpenId.get(identity.getOpenId());
                if (contact == null) {
                    // 单页/权限受限时通讯录可能不完整：不据此判定离职，仅统计
                    missing++;
                    continue;
                }
                String status = contact.status() == null ? "" : contact.status().toUpperCase();
                if ("RESIGNED".equals(status) || "LEFT".equals(status)) {
                    left += markLeft(identity);
                } else if ("INACTIVE".equals(status) || "DISABLED".equals(status)) {
                    disabled += markDisabled(identity);
                }
            }
        }
        String summary = "checked=" + checked + ",left=" + left + ",disabled=" + disabled + ",missing=" + missing;
        log.info("feishu contact reconcile finished: {}", summary);
        audit(0L, AuditOutcome.success(summary));
    }

    private int markLeft(UserIdentity identity) {
        int updated = appUserMapper.updateStatusAndBumpSession(identity.getTenantId(), identity.getUserId(), "LEFT");
        userRoleMapper.delete(Wrappers.<UserRole>lambdaQuery()
                .eq(UserRole::getTenantId, identity.getTenantId())
                .eq(UserRole::getUserId, identity.getUserId()));
        return updated > 0 ? 1 : 0;
    }

    private int markDisabled(UserIdentity identity) {
        return appUserMapper.updateStatusAndBumpSession(identity.getTenantId(), identity.getUserId(), "DISABLED") > 0
                ? 1 : 0;
    }

    private boolean acquireLock() {
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(LOCK_KEY, instanceId, LOCK_TTL);
            return Boolean.TRUE.equals(acquired);
        } catch (RuntimeException e) {
            log.warn("feishu contact reconcile lock unavailable: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private void releaseLock() {
        try {
            redisTemplate.delete(LOCK_KEY);
        } catch (RuntimeException e) {
            log.warn("feishu contact reconcile unlock failed: {}", e.getClass().getSimpleName());
        }
    }

    private void audit(long tenantId, AuditOutcome outcome) {
        try {
            auditService.recordOutcome(null, tenantId, 0L, "feishu.contact.reconcile", "CONTACT_RECONCILE",
                    LocalDate.now(SHANGHAI).toString(), outcome.detail(), outcome.success(),
                    outcome.errorCode(), outcome.errorMessage(), null, null, null);
        } catch (RuntimeException e) {
            log.warn("feishu contact reconcile audit failed: {}", e.getClass().getSimpleName());
        }
    }
}
