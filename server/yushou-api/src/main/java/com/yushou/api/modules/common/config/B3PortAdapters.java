package com.yushou.api.modules.common.config;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.AuditPort;
import com.yushou.api.modules.common.port.ConfirmationPort;
import com.yushou.api.modules.common.port.FileServicePort;
import com.yushou.api.modules.common.port.TaskPort;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.task.service.TaskRunService;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.TraceContext;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.ConfirmationCommandMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.mapper.condition.AttendeeLookupCondition;
import com.yushou.mapper.condition.DirectorySearchCondition;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Confirmation;
import com.yushou.model.entity.FileObject;
import com.yushou.model.entity.Task;
import com.yushou.model.enums.ConfirmationConfirmationType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * B3 端口（{@code modules/common/port}）的真实适配：B3 模块只依赖端口接口，
 * 这里把已有主线的用户/文件/审计/任务服务与确认单写入接到端口上。
 *
 * <p>Step 1 时这些端口的开发占位由 {@link B3PortStubAutoConfiguration} 提供，
 * 占位 Bean 均带 {@code @ConditionalOnMissingBean}，因此本配置注册真实 Bean 后占位自动失效。
 * 飞书相关端口（16.2）仍使用占位，等工具网关就绪后再接入。</p>
 */
@Configuration
public class B3PortAdapters {

    private static final Logger log = LoggerFactory.getLogger(B3PortAdapters.class);

    /** 11.1 参与人 token 解析单次上限（与 MAX_DRAFT_ATTENDEES 一致） */
    private static final int MAX_RESOLVE_TOKENS = 50;
    /** 参与人选择器单次返回上限 */
    private static final int MAX_DIRECTORY_SEARCH_LIMIT = 50;

    // ===================== B1 用户目录 =====================

    @Bean
    public UserDirectoryPort userDirectoryPort(AppUserMapper appUserMapper, UserIdentityMapper identityMapper) {
        return new UserDirectoryPort() {
            @Override
            public Optional<UserInfo> findById(String tenantId, String userId) {
                AppUser user = loadUser(tenantId, userId);
                return user == null ? Optional.empty() : Optional.of(toUserInfo(user));
            }

            @Override
            public List<UserInfo> findByIds(String tenantId, Collection<String> userIds) {
                if (userIds == null || userIds.isEmpty()) {
                    return List.of();
                }
                Long tenant = parseLongOrNull(tenantId);
                if (tenant == null) {
                    return List.of();
                }
                Set<Long> ids = new LinkedHashSet<>();
                for (String raw : userIds) {
                    Long id = parseLongOrNull(raw);
                    if (id != null) {
                        ids.add(id);
                    }
                }
                if (ids.isEmpty()) {
                    return List.of();
                }
                List<AppUser> users = appUserMapper.selectBatchIds(ids);
                List<UserInfo> result = new ArrayList<>();
                for (AppUser user : users == null ? List.<AppUser>of() : users) {
                    if (user != null && tenant.equals(user.getTenantId())) {
                        result.add(toUserInfo(user));
                    }
                }
                return result;
            }

            @Override
            public List<UserMatch> resolveByTokens(String tenantId, Collection<String> tokens) {
                if (tokens == null || tokens.isEmpty()) {
                    return List.of();
                }
                Long tenant = parseLongOrNull(tenantId);
                if (tenant == null) {
                    return List.of();
                }
                LinkedHashSet<String> ordered = new LinkedHashSet<>();
                for (String raw : tokens) {
                    if (raw == null) {
                        continue;
                    }
                    String token = raw.trim();
                    if (token.isEmpty() || token.length() > 64) {
                        continue;
                    }
                    ordered.add(token);
                    if (ordered.size() >= MAX_RESOLVE_TOKENS) {
                        break;
                    }
                }
                if (ordered.isEmpty()) {
                    return List.of();
                }
                Set<Long> userIds = new LinkedHashSet<>();
                List<String> emailsLower = new ArrayList<>();
                List<String> namesLower = new ArrayList<>();
                for (String token : ordered) {
                    if (isDigits(token)) {
                        Long id = parseLongOrNull(token);
                        if (id != null) {
                            userIds.add(id);
                        }
                    } else if (token.indexOf('@') >= 0) {
                        emailsLower.add(token.toLowerCase(Locale.ROOT));
                    } else {
                        namesLower.add(token.toLowerCase(Locale.ROOT));
                    }
                }
                Map<Long, UserInfo> byId = new LinkedHashMap<>();
                if (!userIds.isEmpty()) {
                    List<AppUser> idUsers = appUserMapper.selectBatchIds(userIds);
                    if (idUsers != null) {
                        for (AppUser user : idUsers) {
                            if (isActiveInTenant(user, tenant)) {
                                byId.put(user.getId(), toUserInfo(user));
                            }
                        }
                    }
                }
                List<UserInfo> byText = new ArrayList<>();
                if (!emailsLower.isEmpty() || !namesLower.isEmpty()) {
                    List<AppUser> textUsers = appUserMapper.selectActiveByEmailOrName(
                            new AttendeeLookupCondition(tenant, emailsLower, namesLower));
                    if (textUsers != null) {
                        for (AppUser user : textUsers) {
                            if (isActiveInTenant(user, tenant)) {
                                byText.add(toUserInfo(user));
                            }
                        }
                    }
                }
                List<UserMatch> result = new ArrayList<>();
                for (String token : ordered) {
                    if (isDigits(token)) {
                        Long id = parseLongOrNull(token);
                        UserInfo matched = id == null ? null : byId.get(id);
                        result.add(matched == null ? UserMatch.notFound(token) : UserMatch.matched(token, matched));
                        continue;
                    }
                    boolean emailToken = token.indexOf('@') >= 0;
                    String lower = token.toLowerCase(Locale.ROOT);
                    List<UserInfo> hits = new ArrayList<>();
                    for (UserInfo user : byText) {
                        String candidate = emailToken ? user.email() : user.name();
                        if (candidate != null && !candidate.isBlank()
                                && candidate.trim().toLowerCase(Locale.ROOT).equals(lower)) {
                            hits.add(user);
                        }
                    }
                    if (hits.isEmpty()) {
                        result.add(UserMatch.notFound(token));
                    } else if (hits.size() == 1) {
                        result.add(UserMatch.matched(token, hits.get(0)));
                    } else {
                        result.add(UserMatch.ambiguous(token, hits));
                    }
                }
                return result;
            }

            @Override
            public List<UserInfo> search(String tenantId, String keyword, int limit) {
                Long tenant = parseLongOrNull(tenantId);
                if (tenant == null || keyword == null) {
                    return List.of();
                }
                String kw = keyword.trim().toLowerCase(Locale.ROOT);
                if (kw.isEmpty()) {
                    return List.of();
                }
                if (kw.length() > 100) {
                    kw = kw.substring(0, 100);
                }
                String escaped = kw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
                int max = limit <= 0 ? 10 : Math.min(limit, MAX_DIRECTORY_SEARCH_LIMIT);
                List<AppUser> users = appUserMapper.searchActiveUsers(
                        new DirectorySearchCondition(tenant, escaped, max));
                List<UserInfo> result = new ArrayList<>();
                if (users != null) {
                    for (AppUser user : users) {
                        if (isActiveInTenant(user, tenant)) {
                            result.add(toUserInfo(user));
                        }
                    }
                }
                return result;
            }

            private boolean isActiveInTenant(AppUser user, Long tenant) {
                return user != null && tenant.equals(user.getTenantId())
                        && "ACTIVE".equals(user.getStatus()) && user.getDeletedAt() == null;
            }

            private boolean isDigits(String value) {
                if (value == null || value.isEmpty()) {
                    return false;
                }
                for (int i = 0; i < value.length(); i++) {
                    if (!Character.isDigit(value.charAt(i))) {
                        return false;
                    }
                }
                return true;
            }

            @Override
            public Optional<UserDirectoryPort.UserIdentity> findByFeishuIdentity(String openId, String feishuUserId) {
                com.yushou.model.entity.UserIdentity identity = null;
                if (StringUtils.hasText(openId)) {
                    identity = identityMapper.selectOne(Wrappers.<com.yushou.model.entity.UserIdentity>lambdaQuery()
                            .eq(com.yushou.model.entity.UserIdentity::getOpenId, openId.trim()).last("LIMIT 1"));
                }
                if (identity == null && StringUtils.hasText(feishuUserId)) {
                    identity = identityMapper.selectOne(Wrappers.<com.yushou.model.entity.UserIdentity>lambdaQuery()
                            .eq(com.yushou.model.entity.UserIdentity::getUnionId, feishuUserId.trim()).last("LIMIT 1"));
                }
                if (identity == null || identity.getUserId() == null) {
                    return Optional.empty();
                }
                AppUser user = appUserMapper.selectById(identity.getUserId());
                if (user == null || user.getTenantId() == null
                        || (identity.getTenantId() != null && !identity.getTenantId().equals(user.getTenantId()))) {
                    return Optional.empty();
                }
                return Optional.of(new UserDirectoryPort.UserIdentity(String.valueOf(user.getId()),
                        String.valueOf(user.getTenantId()),
                        nullToEmpty(user.getName()), nullToEmpty(user.getEmail())));
            }

            private AppUser loadUser(String tenantId, String userId) {
                Long tenant = parseLongOrNull(tenantId);
                Long id = parseLongOrNull(userId);
                if (tenant == null || id == null) {
                    return null;
                }
                AppUser user = appUserMapper.selectById(id);
                if (user == null || !tenant.equals(user.getTenantId())) {
                    return null;
                }
                return user;
            }

            private UserInfo toUserInfo(AppUser user) {
                return new UserInfo(String.valueOf(user.getId()), String.valueOf(user.getTenantId()),
                        nullToEmpty(user.getName()), nullToEmpty(user.getEmail()),
                        user.getDeptId() == null ? "" : String.valueOf(user.getDeptId()),
                        nullToEmpty(user.getStatus()));
            }
        };
    }

    // ===================== B1 文件服务 =====================

    @Bean
    public FileServicePort fileServicePort(FileObjectMapper fileObjectMapper) {
        return (tenantId, fileId) -> {
            Long tenant = parseLongOrNull(tenantId);
            Long id = parseLongOrNull(fileId);
            if (tenant == null || id == null) {
                return Optional.empty();
            }
            FileObject file = fileObjectMapper.selectActive(id, tenant);
            if (file == null) {
                return Optional.empty();
            }
            return Optional.of(new FileServicePort.FileMeta(String.valueOf(file.getId()), nullToEmpty(file.getName()),
                    nullToEmpty(file.getMimeType()), file.getSizeBytes() == null ? 0L : file.getSizeBytes(),
                    nullToEmpty(file.getStatus()), nullToEmpty(file.getBizType())));
        };
    }

    // ===================== B1/B2 审计 =====================

    @Bean
    public AuditPort auditPort(AuditService auditService) {
        return event -> {
            if (event == null) {
                return;
            }
            Long tenantId = parseLongOrNull(event.tenantId());
            Long actorId = parseLongOrNull(event.actorId());
            String digest = StringUtils.hasText(event.detail()) ? event.detail() : event.result();
            auditService.record(AuthContext.get(), tenantId == null ? 0L : tenantId,
                    actorId == null ? 0L : actorId, event.action(), event.resourceType(),
                    event.resourceId(), digest);
        };
    }

    // ===================== M2 任务编排 =====================

    @Bean
    public TaskPort taskPort(TaskExecutionService taskExecutionService, ObjectMapper objectMapper,
                             TaskRunService taskRunService) {
        return new TaskPort() {
            @Override
            public TaskCreated createTask(CreateTaskCommand command) {
                if (command == null) {
                    throw new BizException(ErrorCode.PARAM_MISSING, "task command is required");
                }
                Long tenantId = parseLongOrNull(command.tenantId());
                Long userId = parseLongOrNull(command.userId());
                if (tenantId == null || userId == null) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "task command requires numeric tenantId/userId");
                }
                String scene = StringUtils.hasText(command.scene()) ? command.scene() : "GENERAL";
                String title = truncate(command.title() == null ? "" : command.title(), 128);
                Map<String, Object> input = command.input() == null ? Map.of() : command.input();
                long taskId = taskExecutionService.createTask(tenantId, userId, scene, title,
                        null, null, input, null);
                // 6.3：创建后触发执行器（12.4 等场景不再停在 CREATED）；外层事务未提交时延迟到 afterCommit，提交失败可由 13.7 重试
                submitTask(taskRunService, taskId, tenantId, userId, scene);
                return new TaskCreated(String.valueOf(taskId), "CREATED");
            }

            @Override
            public TaskInfo getTask(String taskId) {
                Long id = parseLongOrNull(taskId);
                if (id == null) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "invalid taskId: " + taskId);
                }
                Long tenantId = parseLongOrNull(AuthContext.tenantId());
                Task task = tenantId == null ? null : taskExecutionService.findTask(id, tenantId);
                if (task == null) {
                    throw new BizException(ErrorCode.NOT_FOUND, "task not found: " + taskId);
                }
                Map<String, Object> refs = parseJsonMap(objectMapper, task.getOutputRefs());
                Map<String, Object> error = parseJsonMap(objectMapper, task.getError());
                String errorCode = error.get("errorCode") == null ? "" : String.valueOf(error.get("errorCode"));
                String errorMessage = error.get("errorMessage") == null ? "" : String.valueOf(error.get("errorMessage"));
                return new TaskInfo(String.valueOf(task.getId()), nullToEmpty(task.getScene()),
                        nullToEmpty(task.getStatus()), nullToEmpty(task.getResultSummary()),
                        refs, errorCode, errorMessage);
            }
        };
    }

    // ===================== M2 确认服务 =====================

    @Bean
    public ConfirmationPort confirmationPort(ConfirmationCommandMapper commandMapper, ObjectMapper objectMapper) {
        return new ConfirmationPort() {
            @Override
            public CreatedConfirmation create(CreateConfirmationCommand command) {
                if (command == null) {
                    throw new BizException(ErrorCode.PARAM_MISSING, "confirmation command is required");
                }
                Long tenantId = parseLongOrNull(command.tenantId());
                Long requestedBy = parseLongOrNull(command.requestedBy());
                if (tenantId == null || requestedBy == null) {
                    throw new BizException(ErrorCode.PARAM_INVALID,
                            "confirmation command requires numeric tenantId/requestedBy");
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                if (command.payload() != null) {
                    payload.putAll(command.payload());
                }
                // 主线 ConfirmationService 从 payload.editableFields 读取可修改字段白名单（MODIFY 决策校验用）
                if (command.editableFields() != null && !command.editableFields().isEmpty()) {
                    payload.put("editableFields", new ArrayList<>(command.editableFields()));
                }
                String payloadJson;
                try {
                    payloadJson = objectMapper.writeValueAsString(payload);
                } catch (Exception e) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "confirmation payload is not serializable");
                }
                OffsetDateTime expiresAt = command.expiresAt() != null
                        ? command.expiresAt() : OffsetDateTime.now(ZoneOffset.UTC).plusHours(24);
                long id = SnowflakeIdGenerator.nextId();
                String riskLevel = command.riskLevel() == null ? "MEDIUM" : command.riskLevel().name();
                commandMapper.insertPending(id, tenantId, command.confirmationType().name(),
                        parseLongOrNull(command.taskId()), parseLongOrNull(command.stepId()), requestedBy,
                        truncate(command.title() == null ? "" : command.title(), 128),
                        truncate(command.summary() == null ? "" : command.summary(), 300),
                        payloadJson, riskLevel, expiresAt);
                return new ConfirmationPort.CreatedConfirmation(String.valueOf(id), "PENDING", expiresAt);
            }

            @Override
            public Optional<ExistingConfirmation> findActive(String tenantIdText,
                                                             ConfirmationConfirmationType confirmationType,
                                                             String requestedByText, String payloadField,
                                                             String payloadValue) {
                Long tenantId = parseLongOrNull(tenantIdText);
                Long requestedBy = parseLongOrNull(requestedByText);
                if (tenantId == null || requestedBy == null || confirmationType == null
                        || !StringUtils.hasText(payloadField) || !StringUtils.hasText(payloadValue)) {
                    return Optional.empty();
                }
                Confirmation active = commandMapper.selectActiveByPayloadField(tenantId, confirmationType.name(),
                        requestedBy, payloadField, payloadValue, OffsetDateTime.now(ZoneOffset.UTC));
                if (active == null || active.getId() == null) {
                    return Optional.empty();
                }
                return Optional.of(new ConfirmationPort.ExistingConfirmation(
                        String.valueOf(active.getId()),
                        StringUtils.hasText(active.getStatus()) ? active.getStatus() : "PENDING",
                        active.getExpiresAt()));
            }
        };
    }

    // ===================== helpers =====================

    /**
     * 触发异步执行器；actor 优先取当前请求上下文，后台调用时退化为最小主体。
     * 外层存在未提交事务（如 10.4/10.7 的 {@code @Transactional} 方法）时挂到 {@code afterCommit}，
     * 避免异步线程在事务提交前查询任务行得到空而直接退出、任务永远停在 CREATED。
     */
    private static void submitTask(TaskRunService taskRunService, long taskId, long tenantId,
                                   long userId, String scene) {
        if (taskRunService == null) {
            return;
        }
        UserPrincipal actor = AuthContext.get();
        if (actor == null) {
            actor = new UserPrincipal(String.valueOf(userId), String.valueOf(tenantId), "",
                    "", "", Set.of(), Set.of(), 0);
        }
        final UserPrincipal finalActor = actor;
        final String traceId = TraceContext.currentOrNew();
        Runnable submitAction = () -> {
            try {
                taskRunService.submit(taskId, tenantId, userId, finalActor, scene, traceId);
            } catch (Exception e) {
                log.warn("submit task failed after create, taskId={}, scene={}", taskId, scene, e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submitAction.run();
                }
            });
        } else {
            submitAction.run();
        }
    }

    private static Long parseLongOrNull(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static Map<String, Object> parseJsonMap(ObjectMapper objectMapper, String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return map == null ? new LinkedHashMap<>() : new LinkedHashMap<>(map);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }
}
