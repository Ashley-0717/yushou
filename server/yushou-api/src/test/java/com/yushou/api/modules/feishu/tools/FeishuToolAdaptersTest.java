package com.yushou.api.modules.feishu.tools;

import com.yushou.api.modules.common.port.FileServicePort;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort;
import com.yushou.api.modules.feishu.port.FeishuContactPort;
import com.yushou.api.modules.feishu.port.FeishuDocsPort;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort;
import com.yushou.api.modules.feishu.port.FeishuTaskPort;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 16.2 工具适配器：入参 → 端口命令、结果 → 统一 data 摘要、邮箱脱敏、幂等键透传。 */
class FeishuToolAdaptersTest {

    private static final OffsetDateTime START = OffsetDateTime.parse("2026-12-25T09:00:00+08:00");
    private static final OffsetDateTime END = OffsetDateTime.parse("2026-12-25T10:00:00+08:00");

    private FeishuContactPort contactPort;
    private FeishuImPort imPort;
    private FeishuCalendarPort calendarPort;
    private FeishuTaskPort taskPort;
    private FeishuMinutesPort minutesPort;
    private FeishuDocsPort docsPort;
    private FileServicePort fileServicePort;

    private FeishuContactToolAdapter contactTools;
    private FeishuImToolAdapter imTools;
    private FeishuCalendarToolAdapter calendarTools;
    private FeishuTaskToolAdapter taskTools;
    private FeishuMinutesToolAdapter minutesTools;
    private FeishuDocsToolAdapter docsTools;

    @BeforeEach
    void setUp() {
        contactPort = mock(FeishuContactPort.class);
        imPort = mock(FeishuImPort.class);
        calendarPort = mock(FeishuCalendarPort.class);
        taskPort = mock(FeishuTaskPort.class);
        minutesPort = mock(FeishuMinutesPort.class);
        docsPort = mock(FeishuDocsPort.class);
        fileServicePort = mock(FileServicePort.class);
        contactTools = new FeishuContactToolAdapter(contactPort);
        imTools = new FeishuImToolAdapter(imPort);
        calendarTools = new FeishuCalendarToolAdapter(calendarPort);
        taskTools = new FeishuTaskToolAdapter(taskPort);
        minutesTools = new FeishuMinutesToolAdapter(minutesPort);
        docsTools = new FeishuDocsToolAdapter(docsPort, fileServicePort);
    }

    private Map<String, Object> args(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    private FeishuToolContext ctx() {
        return FeishuToolContext.agent(100L, 200L);
    }

    @Test
    void contactSearchMasksEmailAndForwardsDeptId() {
        when(contactPort.searchUser("张三", "d1")).thenReturn(List.of(
                new FeishuContactPort.ContactUser("u1", "ou_1", "张三", "zhangsan@example.com",
                        "d1", "产品部", "ACTIVE")));

        FeishuToolResult result = contactTools.invoke("feishu_contact_search_user",
                args("query", "张三", "deptId", "d1"), ctx());

        assertThat(result.success()).isTrue();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> users = (List<Map<String, Object>>) result.data().get("users");
        assertThat(users).hasSize(1);
        assertThat(users.get(0).get("email")).isEqualTo("z***@example.com");
        assertThat(users.get(0).get("openId")).isEqualTo("ou_1");
    }

    @Test
    void departmentUsersUsesConfiguredPageSize() {
        when(contactPort.listDepartmentUsers("d1", 30)).thenReturn(List.of());

        FeishuToolResult result = contactTools.invoke("feishu_contact_list_department_users",
                args("deptId", "d1", "pageSize", 30), ctx());

        assertThat(result.data()).containsKey("users");
        verify(contactPort).listDepartmentUsers("d1", 30);
    }

    @Test
    void imSendCardForwardsCardAndIdempotencyKey() {
        Map<String, Object> card = Map.of("type", "template");
        when(imPort.sendCard(any())).thenReturn(new FeishuImPort.SentMessage("om_card"));

        FeishuToolResult result = imTools.invoke("feishu_im_send_card",
                args("receiveIdType", "open_id", "receiveId", "ou_1", "card", card,
                        "idempotencyKey", "idem-000001"), ctx());

        assertThat(result.data().get("messageId")).isEqualTo("om_card");
        ArgumentCaptor<FeishuImPort.SendCardCommand> captor =
                ArgumentCaptor.forClass(FeishuImPort.SendCardCommand.class);
        verify(imPort).sendCard(captor.capture());
        assertThat(captor.getValue().card()).isEqualTo(card);
        assertThat(captor.getValue().idempotencyKey()).isEqualTo("idem-000001");
    }

    @Test
    void imSendTextForwardsIdempotencyKey() {
        when(imPort.sendText(any())).thenReturn(new FeishuImPort.SentMessage("om_text"));
        imTools.invoke("feishu_im_send_text",
                args("receiveIdType", "chat_id", "receiveId", "oc_1", "text", "进度通知",
                        "idempotencyKey", "idem-000002"), ctx());
        ArgumentCaptor<FeishuImPort.SendTextCommand> captor =
                ArgumentCaptor.forClass(FeishuImPort.SendTextCommand.class);
        verify(imPort).sendText(captor.capture());
        assertThat(captor.getValue().receiveIdType()).isEqualTo("chat_id");
        assertThat(captor.getValue().idempotencyKey()).isEqualTo("idem-000002");
    }

    @Test
    void calendarFreeBusyReturnsBusyMapOnly() {
        when(calendarPort.listFreeBusy(List.of("u1"), START, END)).thenReturn(
                Map.of("u1", List.of(new FeishuCalendarPort.BusyRange(START, END))));

        FeishuToolResult result = calendarTools.invoke("feishu_calendar_list_freebusy",
                args("userIds", List.of("u1"), "startTime", START.toString(), "endTime", END.toString()), ctx());

        @SuppressWarnings("unchecked")
        Map<String, Object> busyMap = (Map<String, Object>) result.data().get("busyMap");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> ranges = (List<Map<String, Object>>) busyMap.get("u1");
        assertThat(ranges).hasSize(1);
        assertThat(ranges.get(0).get("startTime")).isEqualTo(START.toString());
        assertThat(ranges.get(0).keySet()).containsExactly("startTime", "endTime");
    }

    @Test
    void calendarCreateUpdateDeletePassCommandsWithIdempotencyKey() {
        when(calendarPort.createEvent(any())).thenReturn(new FeishuCalendarPort.CreatedEvent("evt_1", "url"));
        when(calendarPort.updateEvent(any())).thenReturn(new FeishuCalendarPort.UpdatedEvent("evt_1", true));
        when(calendarPort.deleteEvent("evt_1", "idem-000003"))
                .thenReturn(new FeishuCalendarPort.DeletedEvent("evt_1", true));

        calendarTools.invoke("feishu_calendar_create_event",
                args("summary", "评审", "startTime", START.toString(), "endTime", END.toString(),
                        "attendeeIds", List.of("u1"), "reminderMinutes", List.of(15),
                        "idempotencyKey", "idem-000001"), ctx());
        calendarTools.invoke("feishu_calendar_update_event",
                args("eventId", "evt_1", "summary", "评审改期", "idempotencyKey", "idem-000002"), ctx());
        FeishuToolResult deleted = calendarTools.invoke("feishu_calendar_delete_event",
                args("eventId", "evt_1", "idempotencyKey", "idem-000003"), ctx());

        ArgumentCaptor<FeishuCalendarPort.CreateEventCommand> create =
                ArgumentCaptor.forClass(FeishuCalendarPort.CreateEventCommand.class);
        verify(calendarPort).createEvent(create.capture());
        assertThat(create.getValue().startTime()).isEqualTo(START);
        assertThat(create.getValue().attendeeUserIds()).containsExactly("u1");
        assertThat(create.getValue().reminderMinutes()).containsExactly(15);
        assertThat(create.getValue().idempotencyKey()).isEqualTo("idem-000001");
        assertThat(deleted.data().get("cancelledFlag")).isEqualTo(true);
    }

    @Test
    void taskCreateAndUpdatePassCommands() {
        when(taskPort.createTask(any())).thenReturn(new FeishuTaskPort.CreatedTask("t_1"));
        when(taskPort.updateTask(any())).thenReturn(new FeishuTaskPort.UpdatedTask("t_1", true));

        FeishuToolResult created = taskTools.invoke("feishu_task_create_task",
                args("summary", "跟进需求", "dueTime", END.toString(), "ownerId", "u1",
                        "idempotencyKey", "idem-000001"), ctx());
        taskTools.invoke("feishu_task_update_task",
                args("taskId", "t_1", "status", "DONE", "idempotencyKey", "idem-000002"), ctx());

        assertThat(created.data().get("taskId")).isEqualTo("t_1");
        ArgumentCaptor<FeishuTaskPort.CreateTaskCommand> create =
                ArgumentCaptor.forClass(FeishuTaskPort.CreateTaskCommand.class);
        verify(taskPort).createTask(create.capture());
        assertThat(create.getValue().dueTime()).isEqualTo(END);
        assertThat(create.getValue().idempotencyKey()).isEqualTo("idem-000001");
        ArgumentCaptor<FeishuTaskPort.UpdateTaskCommand> update =
                ArgumentCaptor.forClass(FeishuTaskPort.UpdateTaskCommand.class);
        verify(taskPort).updateTask(update.capture());
        assertThat(update.getValue().status()).isEqualTo("DONE");
    }

    @Test
    void minutesTranscriptSupportsTokenOrUrl() {
        FeishuMinutesPort.Transcript transcript = new FeishuMinutesPort.Transcript(
                "tr_1", "zh", 60_000L,
                List.of(new FeishuMinutesPort.Paragraph("说话人1", 0L, 30_000L, "季度目标")));
        when(minutesPort.getTranscript("min_1")).thenReturn(transcript);
        when(minutesPort.getTranscript("min_url_1")).thenReturn(transcript);

        FeishuToolResult byToken = minutesTools.invoke("feishu_minutes_get_transcript",
                args("minutesToken", "min_1"), ctx());
        minutesTools.invoke("feishu_minutes_get_transcript",
                args("minutesUrl", "https://feishu.cn/minutes/min_url_1"), ctx());

        assertThat(byToken.data().get("transcriptId")).isEqualTo("tr_1");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> paragraphs = (List<Map<String, Object>>) byToken.data().get("paragraphs");
        assertThat(paragraphs.get(0).get("text")).isEqualTo("季度目标");
        verify(minutesPort).getTranscript("min_url_1");
    }

    @Test
    void docsGetContentMapsBlocksAndRevision() {
        when(docsPort.getContent("doc_1")).thenReturn(new FeishuDocsPort.DocContent("需求文档",
                List.of(new FeishuDocsPort.DocBlock("text", "正文", 1)), "rev_3"));

        FeishuToolResult result = docsTools.invoke("feishu_docs_get_content",
                args("docToken", "doc_1"), ctx());

        assertThat(result.data().get("title")).isEqualTo("需求文档");
        assertThat(result.data().get("revision")).isEqualTo("rev_3");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) result.data().get("blocks");
        assertThat(blocks.get(0).get("pageNo")).isEqualTo(1);
    }

    @Test
    void docsUploadFileValidatesFileMetaBeforeCallingPort() {
        when(fileServicePort.findById(eq("100"), eq("f_1"))).thenReturn(Optional.of(
                new FileServicePort.FileMeta("f_1", "纪要.pdf", "application/pdf", 1024L,
                        "AVAILABLE", "DOCUMENT")));
        when(docsPort.uploadFile(any())).thenReturn(new FeishuDocsPort.UploadedDoc("doc_new", "url"));

        FeishuToolResult result = docsTools.invoke("feishu_docs_upload_file",
                args("fileName", "纪要.pdf", "fileId", "f_1", "folderToken", "fld_1",
                        "idempotencyKey", "idem-000001"), ctx());

        assertThat(result.data().get("docToken")).isEqualTo("doc_new");
        ArgumentCaptor<FeishuDocsPort.UploadFileCommand> captor =
                ArgumentCaptor.forClass(FeishuDocsPort.UploadFileCommand.class);
        verify(docsPort).uploadFile(captor.capture());
        assertThat(captor.getValue().fileId()).isEqualTo("f_1");
        assertThat(captor.getValue().folderToken()).isEqualTo("fld_1");
        assertThat(captor.getValue().idempotencyKey()).isEqualTo("idem-000001");
    }

    @Test
    void docsUploadFileRejectsMissingOrUnavailableFile() {
        when(fileServicePort.findById("100", "f_missing")).thenReturn(Optional.empty());
        when(fileServicePort.findById("100", "f_rejected")).thenReturn(Optional.of(
                new FileServicePort.FileMeta("f_rejected", "a.pdf", "application/pdf", 1L,
                        "REJECTED", "DOCUMENT")));

        assertThatThrownBy(() -> docsTools.invoke("feishu_docs_upload_file",
                args("fileName", "a.pdf", "fileId", "f_missing", "idempotencyKey", "idem-000001"), ctx()))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0420"));
        assertThatThrownBy(() -> docsTools.invoke("feishu_docs_upload_file",
                args("fileName", "a.pdf", "fileId", "f_rejected", "idempotencyKey", "idem-000001"), ctx()))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0421"));
    }
}
