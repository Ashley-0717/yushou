package com.yushou.api.modules.common.config;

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
import com.yushou.api.modules.support.ContractTestSupport;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.task.service.TaskRunService;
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
import com.yushou.model.entity.UserIdentity;
import com.yushou.model.enums.ConfirmationConfirmationType;
import com.yushou.model.enums.ConfirmationRiskLevel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B3 端口真实适配（{@link B3PortAdapters}）单测：用户/文件/审计/任务/确认单端口到主线服务的映射。
 */
class B3PortAdaptersTest {

    private static final long TENANT_ID = 1938471029384750000L;
    private static final long USER_ID = 1938471029384751001L;
    private static final long OTHER_TENANT_ID = 1938471029384759999L;
    private static final String TENANT = String.valueOf(TENANT_ID);
    private static final String USER = String.valueOf(USER_ID);

    @AfterEach
    void tearDown() {
        AuthContext.clear();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private UserPrincipal principal() {
        return new UserPrincipal(USER, TENANT, "d-1", "张三", "zhangsan@example.com",
                Set.of("EMPLOYEE"), Set.of("meeting:manage"), 1);
    }

    private AppUser appUser(long id, long tenantId, String name, String email, String status) {
        AppUser user = new AppUser();
        user.setId(id);
        user.setTenantId(tenantId);
        user.setDeptId(300L);
        user.setName(name);
        user.setEmail(email);
        user.setStatus(status);
        return user;
    }

    // ===================== 用户目录 =====================

    @Test
    void userDirectoryPort_findByIdAndBatchRespectTenant() {
        AppUserMapper appUserMapper = mock(AppUserMapper.class);
        UserIdentityMapper identityMapper = mock(UserIdentityMapper.class);
        UserDirectoryPort port = new B3PortAdapters().userDirectoryPort(appUserMapper, identityMapper);
        AppUser user = appUser(2001L, TENANT_ID, "李四", "lisi@example.com", "ACTIVE");
        AppUser otherTenant = appUser(3001L, OTHER_TENANT_ID, "别租户", "other@example.com", "ACTIVE");
        when(appUserMapper.selectById(2001L)).thenReturn(user);
        when(appUserMapper.selectBatchIds(any())).thenReturn(List.of(user, otherTenant));

        Optional<UserDirectoryPort.UserInfo> found = port.findById(TENANT, "2001");
        assertThat(found).isPresent();
        UserDirectoryPort.UserInfo info = found.get();
        assertThat(info.userId()).isEqualTo("2001");
        assertThat(info.tenantId()).isEqualTo(TENANT);
        assertThat(info.name()).isEqualTo("李四");
        assertThat(info.email()).isEqualTo("lisi@example.com");
        assertThat(info.deptId()).isEqualTo("300");
        assertThat(info.status()).isEqualTo("ACTIVE");

        assertThat(port.findById(TENANT, "3001")).isEmpty();
        assertThat(port.findById("999", "2001")).isEmpty();
        assertThat(port.findById(TENANT, "bad")).isEmpty();

        List<UserDirectoryPort.UserInfo> batch = port.findByIds(TENANT, List.of("2001", "3001", "bad", "2001"));
        assertThat(batch).extracting(UserDirectoryPort.UserInfo::userId).containsExactly("2001");
        assertThat(port.findByIds(TENANT, List.of())).isEmpty();
        assertThat(port.findByIds("999", List.of("2001"))).isEmpty();
    }

    @Test
    void userDirectoryPort_mapsFeishuIdentityToPlatformUser() {
        AppUserMapper appUserMapper = mock(AppUserMapper.class);
        UserIdentityMapper identityMapper = mock(UserIdentityMapper.class);
        UserDirectoryPort port = new B3PortAdapters().userDirectoryPort(appUserMapper, identityMapper);
        UserIdentity identity = new UserIdentity();
        identity.setId(9001L);
        identity.setTenantId(TENANT_ID);
        identity.setUserId(2001L);
        identity.setProvider("FEISHU");
        identity.setOpenId("ou_1");
        identity.setUnionId("on_1");
        when(identityMapper.selectOne(any())).thenReturn(identity);
        when(appUserMapper.selectById(2001L)).thenReturn(appUser(2001L, TENANT_ID, "李四", "lisi@example.com", "ACTIVE"));

        Optional<UserDirectoryPort.UserIdentity> mapped = port.findByFeishuIdentity("ou_1", null);

        assertThat(mapped).isPresent();
        assertThat(mapped.get().userId()).isEqualTo("2001");
        assertThat(mapped.get().tenantId()).isEqualTo(TENANT);
        assertThat(mapped.get().name()).isEqualTo("李四");
        assertThat(mapped.get().email()).isEqualTo("lisi@example.com");
        assertThat(port.findByFeishuIdentity("", "")).isEmpty();
    }

    // ===================== 文件服务 =====================

    @Test
    void fileServicePort_mapsFileObjectToFileMeta() {
        FileObjectMapper fileMapper = mock(FileObjectMapper.class);
        FileServicePort port = new B3PortAdapters().fileServicePort(fileMapper);
        FileObject file = new FileObject();
        file.setId(5001L);
        file.setTenantId(TENANT_ID);
        file.setName("meeting.mp3");
        file.setMimeType("audio/mpeg");
        file.setSizeBytes(1024L);
        file.setStatus("AVAILABLE");
        file.setBizType("MEETING_AUDIO");
        when(fileMapper.selectActive(5001L, TENANT_ID)).thenReturn(file);

        Optional<FileServicePort.FileMeta> meta = port.findById(TENANT, "5001");

        assertThat(meta).isPresent();
        assertThat(meta.get().fileId()).isEqualTo("5001");
        assertThat(meta.get().name()).isEqualTo("meeting.mp3");
        assertThat(meta.get().mimeType()).isEqualTo("audio/mpeg");
        assertThat(meta.get().sizeBytes()).isEqualTo(1024L);
        assertThat(meta.get().status()).isEqualTo("AVAILABLE");
        assertThat(meta.get().bizType()).isEqualTo("MEETING_AUDIO");
        assertThat(port.findById(TENANT, "abc")).isEmpty();
    }

    @Test
    void fileServicePort_returnsEmptyWhenFileMissingOrOtherTenant() {
        FileObjectMapper fileMapper = mock(FileObjectMapper.class);
        FileServicePort port = new B3PortAdapters().fileServicePort(fileMapper);
        when(fileMapper.selectActive(5001L, TENANT_ID)).thenReturn(null);
        assertThat(port.findById(TENANT, "5001")).isEmpty();
        assertThat(port.findById(TENANT, "bad")).isEmpty();
    }

    // ===================== 审计 =====================

    @Test
    void auditPort_recordsThroughAuditService() {
        AuditService auditService = mock(AuditService.class);
        AuditPort port = new B3PortAdapters().auditPort(auditService);
        UserPrincipal principal = principal();
        AuthContext.set(principal);

        port.record(new AuditPort.AuditEvent(TENANT, USER, "meeting.create", "MEETING", "1001",
                "SUCCESS", "participantCount=2"));
        verify(auditService).record(principal, TENANT_ID, USER_ID, "meeting.create", "MEETING",
                "1001", "participantCount=2");

        // detail 为空时退回 result 作为摘要
        port.record(new AuditPort.AuditEvent(TENANT, USER, "meeting.update", "MEETING", "1001",
                "FAILED", ""));
        verify(auditService).record(principal, TENANT_ID, USER_ID, "meeting.update", "MEETING",
                "1001", "FAILED");

        port.record(null);
        verify(auditService, org.mockito.Mockito.times(2)).record(any(), anyLong(), anyLong(),
                anyString(), anyString(), anyString(), anyString());
    }

    // ===================== 任务编排 =====================

    @Test
    void taskPort_createTaskDelegatesToTaskExecutionService() {
        TaskExecutionService taskExecutionService = mock(TaskExecutionService.class);
        TaskRunService taskRunService = mock(TaskRunService.class);
        ObjectMapper objectMapper = ContractTestSupport.objectMapper();
        TaskPort port = new B3PortAdapters().taskPort(taskExecutionService, objectMapper, taskRunService);
        when(taskExecutionService.createTask(eq(TENANT_ID), eq(USER_ID), eq("MEETING_MINUTES"),
                eq("会议纪要"), isNull(), isNull(), anyMap(), isNull())).thenReturn(555L);
        Map<String, Object> input = Map.of("meetingId", "1001");

        TaskPort.TaskCreated created = port.createTask(new TaskPort.CreateTaskCommand(
                "MEETING_MINUTES", "会议纪要", TENANT, USER, input));

        assertThat(created.taskId()).isEqualTo("555");
        assertThat(created.status()).isEqualTo("CREATED");
        verify(taskExecutionService).createTask(TENANT_ID, USER_ID, "MEETING_MINUTES", "会议纪要",
                null, null, input, null);
        // 6.3：创建后触发执行器，任务不再停在 CREATED
        verify(taskRunService).submit(eq(555L), eq(TENANT_ID), eq(USER_ID), any(UserPrincipal.class),
                eq("MEETING_MINUTES"), anyString());
    }

    @Test
    void taskPort_createTaskSubmitsWithCurrentActorAndSurvivesSubmitFailure() {
        TaskExecutionService taskExecutionService = mock(TaskExecutionService.class);
        TaskRunService taskRunService = mock(TaskRunService.class);
        ObjectMapper objectMapper = ContractTestSupport.objectMapper();
        TaskPort port = new B3PortAdapters().taskPort(taskExecutionService, objectMapper, taskRunService);
        UserPrincipal actor = principal();
        AuthContext.set(actor);
        when(taskExecutionService.createTask(eq(TENANT_ID), eq(USER_ID), eq("TASK_COLLABORATION"),
                eq("提取待办"), isNull(), isNull(), anyMap(), isNull())).thenReturn(777L);
        org.mockito.Mockito.doThrow(new RuntimeException("executor down"))
                .when(taskRunService).submit(anyLong(), anyLong(), anyLong(), any(), anyString(), anyString());

        TaskPort.TaskCreated created = port.createTask(new TaskPort.CreateTaskCommand(
                "TASK_COLLABORATION", "提取待办", TENANT, USER, Map.of("operation", "EXTRACT_WORK_ITEMS")));

        assertThat(created.taskId()).isEqualTo("777");
        verify(taskRunService).submit(eq(777L), eq(TENANT_ID), eq(USER_ID), eq(actor),
                eq("TASK_COLLABORATION"), anyString());
    }

    @Test
    void taskPort_createTaskDefersSubmitUntilTransactionCommit() {
        TaskExecutionService taskExecutionService = mock(TaskExecutionService.class);
        TaskRunService taskRunService = mock(TaskRunService.class);
        ObjectMapper objectMapper = ContractTestSupport.objectMapper();
        TaskPort port = new B3PortAdapters().taskPort(taskExecutionService, objectMapper, taskRunService);
        UserPrincipal actor = principal();
        AuthContext.set(actor);
        when(taskExecutionService.createTask(eq(TENANT_ID), eq(USER_ID), eq("MEETING_MINUTES"),
                eq("生成会议纪要"), isNull(), isNull(), anyMap(), isNull())).thenReturn(888L);

        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        TaskPort.TaskCreated created = port.createTask(new TaskPort.CreateTaskCommand(
                "MEETING_MINUTES", "生成会议纪要", TENANT, USER, Map.of("operation", "GENERATE_MINUTES")));

        assertThat(created.taskId()).isEqualTo("888");
        // 事务提交前不触发异步线程，避免读不到未提交任务行而永久停在 CREATED
        verify(taskRunService, never()).submit(anyLong(), anyLong(), anyLong(), any(), anyString(), anyString());

        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        for (TransactionSynchronization sync : synchronizations) {
            sync.afterCommit();
        }
        verify(taskRunService, times(1)).submit(eq(888L), eq(TENANT_ID), eq(USER_ID), eq(actor),
                eq("MEETING_MINUTES"), anyString());
    }

    @Test
    void taskPort_createTaskWithoutActiveTransactionSubmitsImmediately() {
        TaskExecutionService taskExecutionService = mock(TaskExecutionService.class);
        TaskRunService taskRunService = mock(TaskRunService.class);
        TaskPort port = new B3PortAdapters().taskPort(taskExecutionService, ContractTestSupport.objectMapper(), taskRunService);
        when(taskExecutionService.createTask(eq(TENANT_ID), eq(USER_ID), eq("MEETING_MINUTES"),
                eq("转写"), isNull(), isNull(), anyMap(), isNull())).thenReturn(889L);
        TransactionSynchronizationManager.initSynchronization();
        try {
            port.createTask(new TaskPort.CreateTaskCommand(
                    "MEETING_MINUTES", "转写", TENANT, USER, Map.of("operation", "TRANSCRIPTION")));
            verify(taskRunService, times(1)).submit(eq(889L), eq(TENANT_ID), eq(USER_ID),
                    any(UserPrincipal.class), eq("MEETING_MINUTES"), anyString());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void taskPort_getTaskMapsStatusRefsAndErrors() {
        TaskExecutionService taskExecutionService = mock(TaskExecutionService.class);
        TaskRunService taskRunService = mock(TaskRunService.class);
        ObjectMapper objectMapper = ContractTestSupport.objectMapper();
        TaskPort port = new B3PortAdapters().taskPort(taskExecutionService, objectMapper, taskRunService);
        AuthContext.set(principal());

        Task task = new Task();
        task.setId(555L);
        task.setTenantId(TENANT_ID);
        task.setScene("MEETING_MINUTES");
        task.setStatus("SUCCEEDED");
        task.setResultSummary("已生成纪要");
        task.setOutputRefs("{\"minutesId\":\"3001\"}");
        task.setError("{}");
        when(taskExecutionService.findTask(555L, TENANT_ID)).thenReturn(task);

        TaskPort.TaskInfo info = port.getTask("555");
        assertThat(info.taskId()).isEqualTo("555");
        assertThat(info.scene()).isEqualTo("MEETING_MINUTES");
        assertThat(info.status()).isEqualTo("SUCCEEDED");
        assertThat(info.resultSummary()).isEqualTo("已生成纪要");
        assertThat(info.outputRefs()).containsEntry("minutesId", "3001");
        assertThat(info.errorCode()).isEmpty();
        assertThat(info.errorMessage()).isEmpty();

        Task failed = new Task();
        failed.setId(556L);
        failed.setTenantId(TENANT_ID);
        failed.setScene("MEETING_MINUTES");
        failed.setStatus("FAILED");
        failed.setResultSummary("");
        failed.setOutputRefs("{}");
        failed.setError("{\"errorCode\":\"C0101\",\"errorMessage\":\"model down\"}");
        when(taskExecutionService.findTask(556L, TENANT_ID)).thenReturn(failed);

        TaskPort.TaskInfo failedInfo = port.getTask("556");
        assertThat(failedInfo.errorCode()).isEqualTo("C0101");
        assertThat(failedInfo.errorMessage()).isEqualTo("model down");

        assertThatThrownBy(() -> port.getTask("abc"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("A0402"));
        assertThatThrownBy(() -> port.getTask("999"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("A0420"));
    }

    // ===================== 确认单 =====================

    @Test
    void confirmationPort_insertsPendingConfirmationWithEditableFields() throws Exception {
        ConfirmationCommandMapper commandMapper = mock(ConfirmationCommandMapper.class);
        ObjectMapper objectMapper = ContractTestSupport.objectMapper();
        ConfirmationPort port = new B3PortAdapters().confirmationPort(commandMapper, objectMapper);
        OffsetDateTime expiresAt = OffsetDateTime.of(2026, 12, 25, 8, 0, 0, 0, ZoneOffset.UTC);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("meetingId", "1001");
        payload.put("message", "请查收");

        ConfirmationPort.CreatedConfirmation created = port.create(new ConfirmationPort.CreateConfirmationCommand(
                TENANT, USER, ConfirmationConfirmationType.MINUTES_DISTRIBUTE,
                "分发会议纪要：产品评审会", "向 2 个接收人分发", ConfirmationRiskLevel.MEDIUM,
                payload, Set.of("message", "recipientUserIds", "actionItems"), expiresAt, null, null));

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(commandMapper).insertPending(anyLong(), eq(TENANT_ID), eq("MINUTES_DISTRIBUTE"),
                isNull(), isNull(), eq(USER_ID), eq("分发会议纪要：产品评审会"), eq("向 2 个接收人分发"),
                payloadCaptor.capture(), eq("MEDIUM"), eq(expiresAt));
        Map<String, Object> saved = objectMapper.readValue(payloadCaptor.getValue(),
                new TypeReference<Map<String, Object>>() {
                });
        assertThat(saved)
                .containsEntry("meetingId", "1001")
                .containsEntry("message", "请查收");
        assertThat(((List<?>) saved.get("editableFields")).stream().map(String::valueOf).toList())
                .containsExactlyInAnyOrder("message", "recipientUserIds", "actionItems");
        assertThat(created.status()).isEqualTo("PENDING");
        assertThat(created.expiresAt()).isEqualTo(expiresAt);
        assertThat(created.confirmationId()).isNotBlank();
        assertThat(Long.parseLong(created.confirmationId())).isPositive();
    }

    @Test
    void confirmationPort_defaultsExpiryRiskLevelAndTruncatesText() throws Exception {
        ConfirmationCommandMapper commandMapper = mock(ConfirmationCommandMapper.class);
        ObjectMapper objectMapper = ContractTestSupport.objectMapper();
        ConfirmationPort port = new B3PortAdapters().confirmationPort(commandMapper, objectMapper);

        port.create(new ConfirmationPort.CreateConfirmationCommand(
                TENANT, USER, ConfirmationConfirmationType.CALENDAR_CREATE,
                "t".repeat(200), "s".repeat(400), null, Map.of(), null, null, null, null));

        ArgumentCaptor<String> titleCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> summaryCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> riskCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<OffsetDateTime> expiresCaptor = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(commandMapper).insertPending(anyLong(), eq(TENANT_ID), eq("CALENDAR_CREATE"),
                isNull(), isNull(), eq(USER_ID), titleCaptor.capture(), summaryCaptor.capture(),
                payloadCaptor.capture(), riskCaptor.capture(), expiresCaptor.capture());
        assertThat(titleCaptor.getValue()).hasSize(128);
        assertThat(summaryCaptor.getValue()).hasSize(300);
        assertThat(riskCaptor.getValue()).isEqualTo("MEDIUM");
        assertThat(expiresCaptor.getValue())
                .isAfter(OffsetDateTime.now(ZoneOffset.UTC).plusHours(23))
                .isBefore(OffsetDateTime.now(ZoneOffset.UTC).plusHours(25));
        Map<String, Object> saved = objectMapper.readValue(payloadCaptor.getValue(),
                new TypeReference<Map<String, Object>>() {
                });
        assertThat(saved).isEmpty();
    }

    @Test
    void confirmationPort_rejectsNonNumericTenantOrRequester() {
        ConfirmationCommandMapper commandMapper = mock(ConfirmationCommandMapper.class);
        ConfirmationPort port = new B3PortAdapters().confirmationPort(commandMapper, ContractTestSupport.objectMapper());
        assertThatThrownBy(() -> port.create(new ConfirmationPort.CreateConfirmationCommand(
                "abc", USER, ConfirmationConfirmationType.MINUTES_DISTRIBUTE, "t", "s",
                ConfirmationRiskLevel.MEDIUM, Map.of(), null, null, null, null)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("A0402"));
        verify(commandMapper, org.mockito.Mockito.never()).insertPending(anyLong(), anyLong(), anyString(),
                any(), any(), anyLong(), anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void confirmationPort_findActiveReturnsExistingPendingConfirmation() {
        ConfirmationCommandMapper commandMapper = mock(ConfirmationCommandMapper.class);
        ObjectMapper objectMapper = ContractTestSupport.objectMapper();
        ConfirmationPort port = new B3PortAdapters().confirmationPort(commandMapper, objectMapper);
        OffsetDateTime expiresAt = OffsetDateTime.of(2026, 12, 26, 6, 0, 0, 0, ZoneOffset.UTC);
        Confirmation row = new Confirmation();
        row.setId(395107526963761152L);
        row.setStatus("PENDING");
        row.setExpiresAt(expiresAt);
        when(commandMapper.selectActiveByPayloadField(eq(TENANT_ID), eq("CALENDAR_CREATE"), eq(USER_ID),
                eq("draftId"), eq("5001"), any(OffsetDateTime.class))).thenReturn(row);

        Optional<ConfirmationPort.ExistingConfirmation> active = port.findActive(TENANT,
                ConfirmationConfirmationType.CALENDAR_CREATE, USER, "draftId", "5001");

        assertThat(active).isPresent();
        assertThat(active.get().confirmationId()).isEqualTo("395107526963761152");
        assertThat(active.get().status()).isEqualTo("PENDING");
        assertThat(active.get().expiresAt()).isEqualTo(expiresAt);

        // 未命中
        when(commandMapper.selectActiveByPayloadField(eq(TENANT_ID), eq("CALENDAR_CREATE"), eq(USER_ID),
                eq("draftId"), eq("5002"), any(OffsetDateTime.class))).thenReturn(null);
        assertThat(port.findActive(TENANT, ConfirmationConfirmationType.CALENDAR_CREATE, USER,
                "draftId", "5002")).isEmpty();

        // 非法入参不查库
        assertThat(port.findActive("abc", ConfirmationConfirmationType.CALENDAR_CREATE, USER,
                "draftId", "5001")).isEmpty();
        assertThat(port.findActive(TENANT, ConfirmationConfirmationType.CALENDAR_CREATE, USER,
                " ", "5001")).isEmpty();
        verify(commandMapper, times(2)).selectActiveByPayloadField(anyLong(), anyString(), anyLong(),
                anyString(), anyString(), any(OffsetDateTime.class));
    }

    @Test
    void userDirectoryPort_resolveByTokensMatchesByNameEmailIdAndKeepsAmbiguity() {
        AppUserMapper appUserMapper = mock(AppUserMapper.class);
        UserDirectoryPort port = new B3PortAdapters().userDirectoryPort(appUserMapper, mock(UserIdentityMapper.class));
        AppUser lisi = appUser(2001L, TENANT_ID, "李四", "lisi@example.com", "ACTIVE");
        AppUser zhangA = appUser(2002L, TENANT_ID, "张伟", "zhangwei@example.com", "ACTIVE");
        AppUser zhangB = appUser(2003L, TENANT_ID, "张伟", "zhangwei2@example.com", "ACTIVE");
        AppUser left = appUser(2004L, TENANT_ID, "王五", "wangwu@example.com", "LEFT");
        AppUser otherTenant = appUser(3001L, OTHER_TENANT_ID, "赵六", "zhaoliu@example.com", "ACTIVE");
        when(appUserMapper.selectBatchIds(any())).thenReturn(List.of(lisi, otherTenant));
        when(appUserMapper.selectActiveByEmailOrName(any()))
                .thenReturn(List.of(lisi, zhangA, zhangB, left, otherTenant));

        List<UserDirectoryPort.UserMatch> matches = port.resolveByTokens(TENANT, List.of(
                "2001", "李四", "张伟", "王五", "LiSi@Example.com", "missing@example.com", "3001", "李四"));

        assertThat(matches).extracting(UserDirectoryPort.UserMatch::token)
                .containsExactly("2001", "李四", "张伟", "王五", "LiSi@Example.com", "missing@example.com", "3001");
        assertThat(matches.get(0).status()).isEqualTo(UserDirectoryPort.MatchStatus.MATCHED);
        assertThat(matches.get(0).user().name()).isEqualTo("李四");
        assertThat(matches.get(1).status()).isEqualTo(UserDirectoryPort.MatchStatus.MATCHED);
        assertThat(matches.get(2).status()).isEqualTo(UserDirectoryPort.MatchStatus.AMBIGUOUS);
        assertThat(matches.get(2).candidates()).extracting(UserDirectoryPort.UserInfo::userId)
                .containsExactly("2002", "2003");
        assertThat(matches.get(2).user()).isNull();
        // 离职用户不参与匹配（ACTIVE 过滤）
        assertThat(matches.get(3).status()).isEqualTo(UserDirectoryPort.MatchStatus.NOT_FOUND);
        // 邮箱忽略大小写匹配
        assertThat(matches.get(4).status()).isEqualTo(UserDirectoryPort.MatchStatus.MATCHED);
        assertThat(matches.get(4).user().userId()).isEqualTo("2001");
        assertThat(matches.get(5).status()).isEqualTo(UserDirectoryPort.MatchStatus.NOT_FOUND);
        // 纯数字 token 按 userId 查，跨租户用户不可见
        assertThat(matches.get(6).status()).isEqualTo(UserDirectoryPort.MatchStatus.NOT_FOUND);

        ArgumentCaptor<AttendeeLookupCondition> captor = ArgumentCaptor.forClass(AttendeeLookupCondition.class);
        verify(appUserMapper).selectActiveByEmailOrName(captor.capture());
        AttendeeLookupCondition condition = captor.getValue();
        assertThat(condition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(condition.emailsLower()).containsExactly("lisi@example.com", "missing@example.com");
        assertThat(condition.namesLower()).containsExactly("李四", "张伟", "王五");
    }

    @Test
    void userDirectoryPort_resolveByTokensCapsTokensAtFifty() {
        AppUserMapper appUserMapper = mock(AppUserMapper.class);
        UserDirectoryPort port = new B3PortAdapters().userDirectoryPort(appUserMapper, mock(UserIdentityMapper.class));
        when(appUserMapper.selectActiveByEmailOrName(any())).thenReturn(List.of());
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            tokens.add("用户" + i);
        }

        List<UserDirectoryPort.UserMatch> matches = port.resolveByTokens(TENANT, tokens);

        assertThat(matches).hasSize(50);
        ArgumentCaptor<AttendeeLookupCondition> captor = ArgumentCaptor.forClass(AttendeeLookupCondition.class);
        verify(appUserMapper).selectActiveByEmailOrName(captor.capture());
        assertThat(captor.getValue().namesLower()).hasSize(50);
    }

    @Test
    void userDirectoryPort_searchEscapesKeywordAndClampsLimit() {
        AppUserMapper appUserMapper = mock(AppUserMapper.class);
        UserDirectoryPort port = new B3PortAdapters().userDirectoryPort(appUserMapper, mock(UserIdentityMapper.class));
        AppUser lisi = appUser(2001L, TENANT_ID, "李四", "lisi@example.com", "ACTIVE");
        when(appUserMapper.searchActiveUsers(any())).thenReturn(List.of(lisi));

        List<UserDirectoryPort.UserInfo> result = port.search(TENANT, " Li%_ ", 999);

        assertThat(result).extracting(UserDirectoryPort.UserInfo::userId).containsExactly("2001");
        ArgumentCaptor<DirectorySearchCondition> captor = ArgumentCaptor.forClass(DirectorySearchCondition.class);
        verify(appUserMapper).searchActiveUsers(captor.capture());
        DirectorySearchCondition condition = captor.getValue();
        assertThat(condition.tenantId()).isEqualTo(TENANT_ID);
        assertThat(condition.keyword()).isEqualTo("li\\%\\_");
        assertThat(condition.limit()).isEqualTo(50);
        assertThat(port.search(TENANT, "   ", 10)).isEmpty();
        assertThat(port.search(TENANT, null, 10)).isEmpty();
    }

}
