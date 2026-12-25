package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.BusyRange;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.CreateEventCommand;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.CreatedEvent;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.DeletedEvent;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.UpdateEventCommand;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.UpdatedEvent;
import com.yushou.api.modules.feishu.port.FeishuContactPort.ContactUser;
import com.yushou.api.modules.feishu.port.FeishuDocsPort.DocContent;
import com.yushou.api.modules.feishu.port.FeishuDocsPort.UploadFileCommand;
import com.yushou.api.modules.feishu.port.FeishuDocsPort.UploadedDoc;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendTextCommand;
import com.yushou.api.modules.feishu.port.FeishuImPort.SentMessage;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort.Transcript;
import com.yushou.api.modules.feishu.port.FeishuTaskPort.CreateTaskCommand;
import com.yushou.api.modules.feishu.port.FeishuTaskPort.CreatedTask;
import com.yushou.api.modules.feishu.port.FeishuTaskPort.UpdateTaskCommand;
import com.yushou.api.modules.feishu.port.FeishuTaskPort.UpdatedTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 6.6 真实飞书适配器联调测试（默认不运行，需显式开启）。
 *
 * <p>运行方式：{@code FEISHU_REAL_IT=true FEISHU_APP_ID=... FEISHU_APP_SECRET=... mvn -o test -Dtest=FeishuRealAdapterIntegrationTest}；
 * 可选环境变量：{@code FEISHU_IT_BASE_URL}（默认 https://open.feishu.cn）、{@code FEISHU_IT_CALENDAR_ID}
 * （应用为所有者的共享日历，未配置则跳过日历日程用例）、{@code FEISHU_IT_CONTACT_OPEN_ID}（用于忙闲查询与任务负责人）、
 * {@code FEISHU_IT_IM_TARGET}（消息发送目标 open_id，未配置则跳过发消息用例）、
 * {@code FEISHU_IT_MINUTES_TOKEN} / {@code FEISHU_IT_DOC_TOKEN}（真实妙记/文档 token，未配置则跳过）、
 * {@code FEISHU_IT_FOLDER_TOKEN}（真实云空间文件夹 token，未配置则跳过上传用例）。</p>
 *
 * <p>所有用例只创建带「联调测试」前缀的临时数据，并在断言后立即删除/取消；不会打印任何密钥。</p>
 */
@EnabledIfEnvironmentVariable(named = "FEISHU_REAL_IT", matches = "true")
class FeishuRealAdapterIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ZoneOffset SHANGHAI = ZoneOffset.ofHours(8);

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static FeishuOpenApiClient client() {
        String base = env("FEISHU_IT_BASE_URL", "https://open.feishu.cn");
        String appId = env("FEISHU_APP_ID", "");
        String secret = env("FEISHU_APP_SECRET", "");
        assumeTrue(!appId.isEmpty() && !secret.isEmpty(), "FEISHU_APP_ID / FEISHU_APP_SECRET not set");
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        FeishuTenantTokenProvider provider = new FeishuTenantTokenProvider(base, appId, secret, MAPPER, http,
                Clock.systemUTC(), Duration.ofSeconds(10));
        return new FeishuOpenApiClient(base, provider, MAPPER, http, Duration.ofSeconds(15), Duration.ofSeconds(20));
    }

    private static String directoryOpenId(FeishuOpenApiClient client) {
        String configured = env("FEISHU_IT_CONTACT_OPEN_ID", "");
        if (!configured.isEmpty()) {
            return configured;
        }
        List<ContactUser> users = new RealFeishuContactPort(client).listDepartmentUsers("0", 50);
        assumeTrue(!users.isEmpty(), "no directory user available");
        return users.get(0).openId();
    }

    @Test
    void contactDirectorySearchAndScopedSearchWork() {
        FeishuOpenApiClient client = client();
        RealFeishuContactPort port = new RealFeishuContactPort(client);

        List<ContactUser> users = port.listDepartmentUsers("0", 50);
        assertThat(users).isNotEmpty();
        ContactUser sample = users.stream()
                .filter(u -> u.name() != null && !u.name().isBlank() && !u.openId().isBlank())
                .findFirst().orElseThrow();
        assertThat(sample.openId()).startsWith("ou_");

        String keyword = sample.name().substring(0, 1);
        List<ContactUser> searched = port.searchUser(keyword, null);
        assertThat(searched).extracting(ContactUser::openId).contains(sample.openId());

        if (!sample.deptId().isBlank()) {
            List<ContactUser> scoped = port.searchUser(keyword, sample.deptId());
            assertThat(scoped).extracting(ContactUser::openId).contains(sample.openId());
        }
    }

    @Test
    void freeBusyReturnsForDirectoryUser() {
        FeishuOpenApiClient client = client();
        String openId = directoryOpenId(client);
        RealFeishuCalendarPort port = new RealFeishuCalendarPort(client, "");
        OffsetDateTime start = OffsetDateTime.now(SHANGHAI).plusDays(1).truncatedTo(ChronoUnit.HOURS);

        Map<String, List<BusyRange>> busy = port.listFreeBusy(List.of(openId), start, start.plusHours(8));

        assertThat(busy).containsKey(openId);
    }

    @Test
    void calendarEventCreateUpdateDeleteLifecycle() {
        String calendarId = env("FEISHU_IT_CALENDAR_ID", "");
        assumeTrue(!calendarId.isEmpty(), "FEISHU_IT_CALENDAR_ID not set");
        FeishuOpenApiClient client = client();
        RealFeishuCalendarPort port = new RealFeishuCalendarPort(client, calendarId);
        OffsetDateTime start = OffsetDateTime.now(SHANGHAI).plusDays(2).truncatedTo(ChronoUnit.HOURS);

        CreatedEvent created = port.createEvent(new CreateEventCommand(
                "【联调测试】御助手日程适配器验证", start, start.plusHours(1),
                List.of(), "线上会议", null, List.of(15), "it-cal-" + System.nanoTime()));
        assertThat(created.eventId()).isNotBlank();
        assertThat(created.meetingUrl()).isNotNull();
        try {
            UpdatedEvent updated = port.updateEvent(new UpdateEventCommand(
                    created.eventId(), "【联调测试】御助手日程适配器验证（已更新）",
                    null, null, null, null, null, null));
            assertThat(updated.updatedFlag()).isTrue();
            assertThat(updated.eventId()).isNotBlank();
        } finally {
            DeletedEvent deleted = port.deleteEvent(created.eventId(), null);
            assertThat(deleted.cancelledFlag()).isTrue();
        }

        // 重复取消按幂等成功处理
        assertThat(port.deleteEvent(created.eventId(), null).cancelledFlag()).isTrue();
    }

    @Test
    void taskCreateUpdateCompleteAndDeleteLifecycle() {
        FeishuOpenApiClient client = client();
        String ownerId = env("FEISHU_IT_CONTACT_OPEN_ID", "");
        RealFeishuTaskPort port = new RealFeishuTaskPort(client);

        CreatedTask created = port.createTask(new CreateTaskCommand(
                "【联调测试】御助手任务适配器验证", "联调自动创建，验证后删除",
                OffsetDateTime.now(SHANGHAI).plusDays(3).truncatedTo(ChronoUnit.SECONDS),
                ownerId.isEmpty() ? null : ownerId, "it-task-" + System.nanoTime()));
        assertThat(created.taskId()).isNotBlank();
        try {
            UpdatedTask updated = port.updateTask(new UpdateTaskCommand(
                    created.taskId(), "【联调测试】御助手任务适配器验证（已更新）", null, null,
                    ownerId.isEmpty() ? null : ownerId, null, null));
            assertThat(updated.updatedFlag()).isTrue();
            UpdatedTask completed = port.updateTask(new UpdateTaskCommand(
                    created.taskId(), null, null, "DONE", null, null, null));
            assertThat(completed.updatedFlag()).isTrue();
        } finally {
            client.delete("/open-apis/task/v2/tasks/" + created.taskId(),
                    Map.of("user_id_type", "open_id"), null);
        }
    }

    @Test
    void imTextSendWorksWhenTargetConfigured() {
        String target = env("FEISHU_IT_IM_TARGET", "");
        assumeTrue(!target.isEmpty(), "FEISHU_IT_IM_TARGET not set");
        RealFeishuImPort port = new RealFeishuImPort(client(), MAPPER);

        SentMessage sent = port.sendText(new SendTextCommand("open_id", target,
                "【联调测试】御助手飞书消息适配器验证消息，可忽略。", "it-im-" + System.nanoTime()));

        assertThat(sent.messageId()).isNotBlank();
    }

    @Test
    void minutesTranscriptWorksWhenTokenProvided() {
        String token = env("FEISHU_IT_MINUTES_TOKEN", "");
        assumeTrue(!token.isEmpty(), "FEISHU_IT_MINUTES_TOKEN not set");

        Transcript transcript = new RealFeishuMinutesPort(client()).getTranscript(token);

        assertThat(transcript).isNotNull();
    }

    @Test
    void docsContentWorksWhenTokenProvided() {
        String token = env("FEISHU_IT_DOC_TOKEN", "");
        assumeTrue(!token.isEmpty(), "FEISHU_IT_DOC_TOKEN not set");

        DocContent content = new RealFeishuDocsPort(client(), null).getContent(token);

        assertThat(content.title()).isNotNull();
    }

    @Test
    void docsUploadFileWorksWithRealFolderAndIdempotentKey() {
        String folderToken = env("FEISHU_IT_FOLDER_TOKEN", "");
        assumeTrue(!folderToken.isEmpty(), "FEISHU_IT_FOLDER_TOKEN not set");
        FeishuOpenApiClient client = client();
        byte[] bytes = "【联调测试】御助手云文档上传适配器验证内容，验证后立即删除。".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        RealFeishuDocsPort port = new RealFeishuDocsPort(client, fileId -> bytes);
        String key = "it-docs-upload-" + System.nanoTime();
        String uploadedToken = null;
        try {
            UploadedDoc uploaded = port.uploadFile(new UploadFileCommand(
                    "yushou-it-" + System.nanoTime() + ".txt", "it-file-1", folderToken, key));
            assertThat(uploaded.docToken()).isNotBlank();
            uploadedToken = uploaded.docToken();

            // 同一 idempotencyKey 重放返回首次结果，不重复上传
            UploadedDoc replayed = port.uploadFile(new UploadFileCommand(
                    "yushou-it-renamed.txt", "it-file-1", folderToken, key));
            assertThat(replayed.docToken()).isEqualTo(uploadedToken);
        } finally {
            if (uploadedToken != null) {
                client.delete("/open-apis/drive/v1/files/" + uploadedToken,
                        Map.of("type", "file"), null);
            }
        }
    }
}
