package com.yushou.api.modules;

import com.yushou.api.modules.common.config.B3PortStubAutoConfiguration;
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
import com.yushou.common.exception.BizException;
import com.yushou.model.enums.ConfirmationConfirmationType;
import com.yushou.model.enums.ConfirmationRiskLevel;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 端口开发占位实现校验：默认全部注册；真实 Bean 存在时占位自动退让；写/外部读取占位明确抛 C0201。
 */
class PortStubAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(B3PortStubAutoConfiguration.class));

    @Test
    void autoConfigurationImportsFileRegistersStubConfiguration() throws Exception {
        String content = new String(new ClassPathResource(
                "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(content).contains(B3PortStubAutoConfiguration.class.getName());
    }

    @Test
    void allPortsHaveDevStubsByDefault() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(TaskPort.class);
            assertThat(context).hasSingleBean(ConfirmationPort.class);
            assertThat(context).hasSingleBean(UserDirectoryPort.class);
            assertThat(context).hasSingleBean(FileServicePort.class);
            assertThat(context).hasSingleBean(AuditPort.class);
            assertThat(context).hasSingleBean(ConversationEntryPort.class);
            assertThat(context).hasSingleBean(FeishuCalendarPort.class);
            assertThat(context).hasSingleBean(FeishuTaskPort.class);
            assertThat(context).hasSingleBean(FeishuImPort.class);
            assertThat(context).hasSingleBean(FeishuMinutesPort.class);
            assertThat(context).hasSingleBean(FeishuContactPort.class);
            assertThat(context).hasSingleBean(FeishuDocsPort.class);

            TaskPort.TaskCreated task = context.getBean(TaskPort.class).createTask(
                    new TaskPort.CreateTaskCommand("MEETING_MINUTES", "会议纪要", "1", "2", Map.of("meetingId", "m1")));
            assertThat(task.taskId()).startsWith("stub-task-");
            assertThat(task.status()).isEqualTo("CREATED");

            ConfirmationPort.CreatedConfirmation confirmation = context.getBean(ConfirmationPort.class).create(
                    new ConfirmationPort.CreateConfirmationCommand("1", "2",
                            ConfirmationConfirmationType.CALENDAR_CREATE, "创建日程", "摘要",
                            ConfirmationRiskLevel.MEDIUM, Map.of(), Set.of("title"), null, null, null));
            assertThat(confirmation.confirmationId()).startsWith("stub-confirmation-");
            assertThat(confirmation.status()).isEqualTo("PENDING");
            assertThat(confirmation.expiresAt()).isNotNull();

            assertThat(context.getBean(UserDirectoryPort.class).findById("1", "2")).isEmpty();
            assertThat(context.getBean(FileServicePort.class).findById("1", "f1")).isEmpty();
            assertThat(context.getBean(FeishuContactPort.class).searchUser("陈", null)).isEmpty();

            assertThatThrownBy(() -> context.getBean(FeishuCalendarPort.class)
                    .listFreeBusy(List.of("u1"), OffsetDateTime.now(), OffsetDateTime.now()))
                    .isInstanceOf(BizException.class)
                    .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("C0201"))
                    .hasMessageContaining("dev stub");
            assertThatThrownBy(() -> context.getBean(FeishuMinutesPort.class).getTranscript("tok"))
                    .isInstanceOf(BizException.class)
                    .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("C0201"));
            assertThatThrownBy(() -> context.getBean(FeishuDocsPort.class).getContent("doc"))
                    .isInstanceOf(BizException.class)
                    .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("C0201"));
        });
    }

    @Test
    void realBeanOverridesOnlyMatchingStub() {
        runner.withUserConfiguration(CustomTaskPortConfig.class).run(context -> {
            assertThat(context).hasSingleBean(TaskPort.class);
            TaskPort.TaskCreated task = context.getBean(TaskPort.class).createTask(
                    new TaskPort.CreateTaskCommand("MEETING_MINUTES", "t", "1", "2", Map.of()));
            assertThat(task.taskId()).isEqualTo("real-task-1");
            // 其余端口仍由占位实现提供
            assertThat(context).hasSingleBean(ConfirmationPort.class);
            assertThat(context).hasSingleBean(FeishuCalendarPort.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomTaskPortConfig {
        @Bean
        TaskPort customTaskPort() {
            return new TaskPort() {
                @Override
                public TaskCreated createTask(CreateTaskCommand command) {
                    return new TaskCreated("real-task-1", "CREATED");
                }

                @Override
                public TaskInfo getTask(String taskId) {
                    return new TaskInfo(taskId, "", "SUCCEEDED", "", Map.of(), "", "");
                }
            };
        }
    }
}
