package com.yushou.api.modules.feishu.port;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * 飞书 6 个业务端口的 Mock 适配器（{@code yushou.feishu.mock-enabled=true} 时生效）。
 *
 * <p>用于 6.2/6.3/6.4 阶段在未开通飞书应用权限前完成确认单回写、任务产出与 Webhook 消费的端到端联调：
 * 所有写操作返回按幂等键/内容生成的确定性假 ID（同一幂等键重复调用返回同一 ID），不请求飞书开放平台。
 * 开关关闭时不注册任何 Bean，由 {@code B3PortStubAutoConfiguration} 的占位实现或 6.1 真实适配器接管。</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "yushou.feishu", name = "mock-enabled", havingValue = "true")
public class MockFeishuPortConfiguration {

    private static final String EVENT_PREFIX = "mock_evt_";
    private static final String TASK_PREFIX = "mock_task_";
    private static final String MESSAGE_PREFIX = "mock_msg_";

    @Bean
    @ConditionalOnMissingBean(FeishuCalendarPort.class)
    public FeishuCalendarPort mockFeishuCalendarPort() {
        return new FeishuCalendarPort() {
            @Override
            public Map<String, List<BusyRange>> listFreeBusy(List<String> userIds, OffsetDateTime startTime,
                                                             OffsetDateTime endTime) {
                return Map.of();
            }

            @Override
            public CreatedEvent createEvent(CreateEventCommand command) {
                String key = command == null || command.idempotencyKey() == null ? ""
                        : command.idempotencyKey();
                return new CreatedEvent(EVENT_PREFIX + hash(key), "");
            }

            @Override
            public UpdatedEvent updateEvent(UpdateEventCommand command) {
                String eventId = command == null ? "" : nullToEmpty(command.eventId());
                return new UpdatedEvent(eventId, true);
            }

            @Override
            public DeletedEvent deleteEvent(String eventId, String idempotencyKey) {
                return new DeletedEvent(nullToEmpty(eventId), true);
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(FeishuTaskPort.class)
    public FeishuTaskPort mockFeishuTaskPort() {
        return new FeishuTaskPort() {
            @Override
            public CreatedTask createTask(CreateTaskCommand command) {
                String key = command == null || command.idempotencyKey() == null ? ""
                        : command.idempotencyKey();
                return new CreatedTask(TASK_PREFIX + hash(key));
            }

            @Override
            public UpdatedTask updateTask(UpdateTaskCommand command) {
                String taskId = command == null ? "" : nullToEmpty(command.taskId());
                return new UpdatedTask(taskId, true);
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(FeishuImPort.class)
    public FeishuImPort mockFeishuImPort() {
        return new FeishuImPort() {
            @Override
            public SentMessage sendCard(SendCardCommand command) {
                String key = command == null || command.idempotencyKey() == null ? ""
                        : command.idempotencyKey();
                return new SentMessage(MESSAGE_PREFIX + hash(key));
            }

            @Override
            public SentMessage sendText(SendTextCommand command) {
                String key = command == null || command.idempotencyKey() == null ? ""
                        : command.idempotencyKey();
                return new SentMessage(MESSAGE_PREFIX + hash(key));
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(FeishuMinutesPort.class)
    public FeishuMinutesPort mockFeishuMinutesPort() {
        return minutesToken -> new FeishuMinutesPort.Transcript(
                "mock_transcript_" + hash(nullToEmpty(minutesToken)),
                "zh",
                60_000L,
                List.of(new FeishuMinutesPort.Paragraph("说话人1", 0L, 30_000L,
                                "本次会议主要讨论季度目标与待办分工。"),
                        new FeishuMinutesPort.Paragraph("说话人2", 30_000L, 60_000L,
                                "确认由产品负责人跟进需求清单，下周完成评审。")));
    }

    @Bean
    @ConditionalOnMissingBean(FeishuContactPort.class)
    public FeishuContactPort mockFeishuContactPort() {
        return new FeishuContactPort() {
            @Override
            public List<ContactUser> searchUser(String query, String deptId) {
                return List.of();
            }

            @Override
            public List<ContactUser> listDepartmentUsers(String deptId, int pageSize) {
                return List.of();
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(FeishuDocsPort.class)
    public FeishuDocsPort mockFeishuDocsPort() {
        return new FeishuDocsPort() {
            @Override
            public DocContent getContent(String docToken) {
                return new DocContent("Mock 文档 " + nullToEmpty(docToken),
                        List.of(new DocBlock("paragraph", "Mock 云文档正文内容。", 1)),
                        "mock-revision-1");
            }

            @Override
            public UploadedDoc uploadFile(UploadFileCommand command) {
                String key = command == null || command.idempotencyKey() == null ? ""
                        : command.idempotencyKey();
                String token = "mock_doc_" + hash(key);
                return new UploadedDoc(token, "https://mock.feishu.local/docs/" + token);
            }
        };
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (Exception e) {
            throw new IllegalStateException("hash failed", e);
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
