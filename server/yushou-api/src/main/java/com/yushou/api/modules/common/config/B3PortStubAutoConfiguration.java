package com.yushou.api.modules.common.config;

import com.yushou.api.modules.common.port.AuditPort;
import com.yushou.api.modules.common.port.ConfirmationPort;
import com.yushou.api.modules.common.port.ConversationEntryPort;
import com.yushou.api.modules.common.port.FileServicePort;
import com.yushou.api.modules.common.port.TaskPort;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort;
import com.yushou.api.modules.feishu.port.FeishuContactPort;
import com.yushou.api.modules.feishu.port.FeishuDocsPort;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort;
import com.yushou.api.modules.feishu.port.FeishuTaskPort;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * B3 外部依赖端口（M2 任务/确认、B1 用户/文件/审计、飞书开放平台）的开发占位实现。
 *
 * <p>以自动配置（{@code META-INF/spring/...AutoConfiguration.imports}）方式注册，
 * 每个 Bean 均带 {@link ConditionalOnMissingBean}：一旦 M2/B1 或真实飞书适配器提供同类型 Bean，
 * 占位实现自动失效，业务代码无需改动。</p>
 *
 * <p>占位行为约定：</p>
 * <ul>
 *   <li>任务/确认：返回可用的假 ID（contract 202 流程可在本地跑通），日志标注 stub；</li>
 *   <li>目录/文件：返回空结果，不虚构用户或文件；</li>
 *   <li>审计/会话入口：只记录应用日志，真正落库/编排由真实实现接管；</li>
 *   <li>飞书写操作与妙记/云文档读取：明确抛出 C0201（不伪造外部成功），联系人与部门搜索返回空列表。</li>
 * </ul>
 */
@Slf4j
@AutoConfiguration
public class B3PortStubAutoConfiguration {

    private static final AtomicLong SEQ = new AtomicLong();

    private static String stubId(String prefix) {
        return prefix + SEQ.incrementAndGet();
    }

    private static BizException feishuStubUnavailable(String operation) {
        return BizException.of(ErrorCode.FEISHU_API_ERROR,
                "dev stub: feishu " + operation + " is not configured");
    }

    // ===================== M2 任务 / 确认 =====================

    @Bean
    @ConditionalOnMissingBean(TaskPort.class)
    public TaskPort taskPortStub() {
        return new StubTaskPort();
    }

    @Bean
    @ConditionalOnMissingBean(ConfirmationPort.class)
    public ConfirmationPort confirmationPortStub() {
        return new StubConfirmationPort();
    }

    // ===================== B1 用户 / 文件 / 审计 / 会话入口 =====================

    @Bean
    @ConditionalOnMissingBean(UserDirectoryPort.class)
    public UserDirectoryPort userDirectoryPortStub() {
        return new StubUserDirectoryPort();
    }

    @Bean
    @ConditionalOnMissingBean(FileServicePort.class)
    public FileServicePort fileServicePortStub() {
        return new StubFileServicePort();
    }

    @Bean
    @ConditionalOnMissingBean(AuditPort.class)
    public AuditPort auditPortStub() {
        return new StubAuditPort();
    }

    @Bean
    @ConditionalOnMissingBean(ConversationEntryPort.class)
    public ConversationEntryPort conversationEntryPortStub() {
        return new StubConversationEntryPort();
    }

    // ===================== 飞书开放平台 =====================

    @Bean
    @ConditionalOnMissingBean(FeishuCalendarPort.class)
    public FeishuCalendarPort feishuCalendarPortStub() {
        return new StubFeishuCalendarPort();
    }

    @Bean
    @ConditionalOnMissingBean(FeishuTaskPort.class)
    public FeishuTaskPort feishuTaskPortStub() {
        return new StubFeishuTaskPort();
    }

    @Bean
    @ConditionalOnMissingBean(FeishuImPort.class)
    public FeishuImPort feishuImPortStub() {
        return new StubFeishuImPort();
    }

    @Bean
    @ConditionalOnMissingBean(FeishuMinutesPort.class)
    public FeishuMinutesPort feishuMinutesPortStub() {
        return new StubFeishuMinutesPort();
    }

    @Bean
    @ConditionalOnMissingBean(FeishuContactPort.class)
    public FeishuContactPort feishuContactPortStub() {
        return new StubFeishuContactPort();
    }

    @Bean
    @ConditionalOnMissingBean(FeishuDocsPort.class)
    public FeishuDocsPort feishuDocsPortStub() {
        return new StubFeishuDocsPort();
    }

    // ===================== 占位实现 =====================

    static class StubTaskPort implements TaskPort {
        @Override
        public TaskCreated createTask(CreateTaskCommand command) {
            String taskId = stubId("stub-task-");
            log.warn("[dev-stub] TaskPort.createTask -> {} (scene={}, title={})",
                    taskId, command == null ? null : command.scene(), command == null ? null : command.title());
            return new TaskCreated(taskId, "CREATED");
        }

        @Override
        public TaskInfo getTask(String taskId) {
            return new TaskInfo(taskId, "", "CREATED", "", Map.of(), "", "");
        }
    }

    static class StubConfirmationPort implements ConfirmationPort {
        @Override
        public CreatedConfirmation create(CreateConfirmationCommand command) {
            String id = stubId("stub-confirmation-");
            OffsetDateTime expiresAt = command != null && command.expiresAt() != null
                    ? command.expiresAt()
                    : OffsetDateTime.now(ZoneOffset.UTC).plusHours(24);
            log.warn("[dev-stub] ConfirmationPort.create -> {} (type={}, title={})",
                    id, command == null ? null : command.confirmationType(),
                    command == null ? null : command.title());
            return new CreatedConfirmation(id, "PENDING", expiresAt);
        }
    }

    static class StubUserDirectoryPort implements UserDirectoryPort {
        @Override
        public Optional<UserInfo> findById(String tenantId, String userId) {
            return Optional.empty();
        }

        @Override
        public List<UserInfo> findByIds(String tenantId, Collection<String> userIds) {
            return List.of();
        }

        @Override
        public Optional<UserIdentity> findByFeishuIdentity(String openId, String feishuUserId) {
            return Optional.empty();
        }

        @Override
        public List<UserMatch> resolveByTokens(String tenantId, Collection<String> tokens) {
            return List.of();
        }

        @Override
        public List<UserInfo> search(String tenantId, String keyword, int limit) {
            return List.of();
        }
    }

    static class StubFileServicePort implements FileServicePort {
        @Override
        public Optional<FileMeta> findById(String tenantId, String fileId) {
            return Optional.empty();
        }
    }

    static class StubAuditPort implements AuditPort {
        @Override
        public void record(AuditEvent event) {
            log.info("[dev-stub] audit action={}, resourceType={}, resourceId={}, result={}",
                    event == null ? null : event.action(),
                    event == null ? null : event.resourceType(),
                    event == null ? null : event.resourceId(),
                    event == null ? null : event.result());
        }
    }

    static class StubConversationEntryPort implements ConversationEntryPort {
        @Override
        public SubmitResult submit(ConversationMessage message) {
            String conversationId = stubId("stub-conversation-");
            log.warn("[dev-stub] ConversationEntryPort.submit accepted messageId={} -> {} (not persisted)",
                    message == null ? null : message.messageId(), conversationId);
            return new SubmitResult(conversationId, true);
        }
    }

    static class StubFeishuCalendarPort implements FeishuCalendarPort {
        @Override
        public Map<String, List<BusyRange>> listFreeBusy(List<String> userIds, OffsetDateTime startTime,
                                                         OffsetDateTime endTime) {
            throw feishuStubUnavailable("calendar.listFreeBusy");
        }

        @Override
        public CreatedEvent createEvent(CreateEventCommand command) {
            throw feishuStubUnavailable("calendar.createEvent");
        }

        @Override
        public UpdatedEvent updateEvent(UpdateEventCommand command) {
            throw feishuStubUnavailable("calendar.updateEvent");
        }

        @Override
        public DeletedEvent deleteEvent(String eventId, String idempotencyKey) {
            throw feishuStubUnavailable("calendar.deleteEvent");
        }
    }

    static class StubFeishuTaskPort implements FeishuTaskPort {
        @Override
        public CreatedTask createTask(CreateTaskCommand command) {
            throw feishuStubUnavailable("task.createTask");
        }

        @Override
        public UpdatedTask updateTask(UpdateTaskCommand command) {
            throw feishuStubUnavailable("task.updateTask");
        }
    }

    static class StubFeishuImPort implements FeishuImPort {
        @Override
        public SentMessage sendCard(SendCardCommand command) {
            throw feishuStubUnavailable("im.sendCard");
        }

        @Override
        public SentMessage sendText(SendTextCommand command) {
            throw feishuStubUnavailable("im.sendText");
        }
    }

    static class StubFeishuMinutesPort implements FeishuMinutesPort {
        @Override
        public Transcript getTranscript(String minutesToken) {
            throw feishuStubUnavailable("minutes.getTranscript");
        }
    }

    static class StubFeishuContactPort implements FeishuContactPort {
        @Override
        public List<ContactUser> searchUser(String query, String deptId) {
            return List.of();
        }

        @Override
        public List<ContactUser> listDepartmentUsers(String deptId, int pageSize) {
            return List.of();
        }
    }

    static class StubFeishuDocsPort implements FeishuDocsPort {
        @Override
        public DocContent getContent(String docToken) {
            throw feishuStubUnavailable("docs.getContent");
        }

        @Override
        public UploadedDoc uploadFile(UploadFileCommand command) {
            throw feishuStubUnavailable("docs.uploadFile");
        }
    }
}
