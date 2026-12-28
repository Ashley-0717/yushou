package com.yushou.api.storage.render;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AuditLogMapper;
import com.yushou.model.entity.AuditLog;
import com.yushou.model.entity.ExportTask;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SimpleExportContentRendererTest {

    private static final long TENANT = 1000L;

    private AuditLogMapper auditLogMapper;
    private SimpleExportContentRenderer renderer;

    @BeforeAll
    static void initTableInfo() {
        // 纯单元测试没有 Spring 容器，手动初始化实体映射缓存以检查条件 SQL
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AuditLog.class);
    }

    @BeforeEach
    void setUp() {
        auditLogMapper = mock(AuditLogMapper.class);
        renderer = new SimpleExportContentRenderer(auditLogMapper, new ObjectMapper());
    }

    private ExportTask auditTask(String options) {
        ExportTask task = new ExportTask();
        task.setId(9001L);
        task.setTenantId(TENANT);
        task.setUserId(2000L);
        task.setSourceType("AUDIT_LOG");
        task.setFormat("CSV");
        task.setOptions(options);
        return task;
    }

    private AuditLog row() {
        AuditLog a = new AuditLog();
        a.setId(7001L);
        a.setTenantId(TENANT);
        a.setTraceId("trace-abc");
        a.setTaskId(3001L);
        a.setUserId(2000L);
        a.setUserName("林晓彤");
        a.setRoleCodes("[\"SECURITY_AUDITOR\",\"EMPLOYEE\"]");
        a.setActorType("USER");
        a.setAction("AUDIT_QUERY");
        a.setResourceType("audit_log");
        a.setResourceId("7001");
        a.setResult("SUCCESS");
        a.setErrorCode("");
        a.setErrorMessage("");
        a.setClientIp("203.0.113.45");
        a.setOccurredAt(OffsetDateTime.of(2026, 12, 28, 8, 0, 0, 0, ZoneOffset.UTC));
        return a;
    }

    @Test
    @SuppressWarnings("unchecked")
    void rendersAuditCsvWithFiltersAndMaskedIp() {
        when(auditLogMapper.selectList(any())).thenReturn(List.of(row()));
        String options = "{\"traceId\":\"trace-abc\",\"userId\":\"2000\",\"result\":\"SUCCESS\","
                + "\"startTime\":\"2026-12-21 00:00:00\",\"endTime\":\"2026-12-28 23:59:59\"}";

        ExportContentRenderer.RenderedExport rendered = renderer.render(auditTask(options));
        String csv = new String(rendered.content(), StandardCharsets.UTF_8);

        assertThat(rendered.fileName()).startsWith("audit_log-all-").endsWith(".csv");
        assertThat(csv).startsWith("\uFEFF");
        assertThat(csv).contains("auditId,occurredAt(UTC),userName,roleCodes,actorType,action");
        assertThat(csv).contains("\"7001\",\"2026-12-28 08:00:00\",\"林晓彤\",\"SECURITY_AUDITOR|EMPLOYEE\",\"USER\","
                + "\"AUDIT_QUERY\",\"audit_log\",\"7001\",\"SUCCESS\"");
        assertThat(csv).contains("\"trace-abc\",\"3001\"");
        // 客户端 IP 脱敏：仅保留前两段
        assertThat(csv).contains("\"203.0.*.*\"");
        assertThat(csv).doesNotContain("203.0.113.45");

        ArgumentCaptor<LambdaQueryWrapper<AuditLog>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(auditLogMapper).selectList(captor.capture());
        String segment = captor.getValue().getSqlSegment();
        assertThat(segment).contains("tenant_id");
        assertThat(segment).contains("trace_id");
        assertThat(segment).contains("ORDER BY");
        assertThat(captor.getValue().getParamNameValuePairs().values())
                .contains(TENANT, "trace-abc", 2000L, "SUCCESS");
    }

    @Test
    void escapesCellsAndSanitizesFormulaAndNewlines() {
        AuditLog a = row();
        a.setUserName("=SUM(A1)");
        a.setResourceId("a,\"b\"");
        a.setErrorMessage("line1\nline2");
        when(auditLogMapper.selectList(any())).thenReturn(List.of(a));

        String csv = new String(renderer.render(auditTask("{}")).content(), StandardCharsets.UTF_8);

        assertThat(csv).contains("\"'=SUM(A1)\"");
        assertThat(csv).contains("\"a,\"\"b\"\"\"");
        assertThat(csv).contains("\"line1 line2\"");
        // 除表头与记录结尾外，一条审计只占一行
        assertThat(csv.strip().split("\r\n")).hasSize(2);
    }

    @Test
    void rejectsInvalidAuditFilters() {
        assertThatThrownBy(() -> renderer.render(auditTask("{\"result\":\"UNKNOWN\"}")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");
        assertThatThrownBy(() -> renderer.render(auditTask("{\"userId\":\"abc\"}")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");
        assertThatThrownBy(() -> renderer.render(auditTask(
                "{\"startTime\":\"2026-01-01 00:00:00\",\"endTime\":\"2026-06-01 00:00:00\"}")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0403");
        assertThatThrownBy(() -> renderer.render(auditTask(
                "{\"startTime\":\"2026-12-28 00:00:00\",\"endTime\":\"2026-12-27 00:00:00\"}")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");
    }

    @Test
    void keepsPlaceholderForOtherSources() {
        ExportTask task = auditTask("{}");
        task.setSourceType("WORK_ITEM_BOARD");
        task.setFormat("CSV");
        task.setSourceId(123L);

        String csv = new String(renderer.render(task).content(), StandardCharsets.UTF_8);

        assertThat(csv).contains("sourceType,sourceId,format,generatedAt");
        assertThat(csv).contains("WORK_ITEM_BOARD,123,CSV");
    }
}
