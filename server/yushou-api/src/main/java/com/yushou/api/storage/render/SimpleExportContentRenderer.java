package com.yushou.api.storage.render;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.storage.model.ExportFormat;
import com.yushou.api.storage.model.ExportSourceType;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AuditLogMapper;
import com.yushou.model.entity.AuditLog;
import com.yushou.model.entity.ExportTask;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 最小导出渲染器：AUDIT_LOG 按查询条件输出真实 CSV 审计日志；其余来源暂为摘要占位文本。
 *
 * <p>TODO 后续迭代：按 sourceType 读取各自业务表，并用 POI/PDF 组件输出对应格式；
 * 当前先打通导出任务状态机、文件落库与下载链路，便于各场景接入时只替换本类。</p>
 */
@Component
@RequiredArgsConstructor
public class SimpleExportContentRenderer implements ExportContentRenderer {

    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter OPTION_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final long MAX_RANGE_DAYS = 90;
    private static final int MAX_ROWS = 50_000;
    private static final int MAX_TEXT_LENGTH = 500;
    private static final String AUDIT_CSV_HEADER = String.join(",",
            "auditId", "occurredAt(UTC)", "userName", "roleCodes", "actorType", "action",
            "resourceType", "resourceId", "result", "errorCode", "errorMessage",
            "traceId", "taskId", "agentCode", "toolName", "paramsDigest", "resultDigest",
            "confirmUserId", "confirmAt(UTC)", "clientIp");

    private final AuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    @Override
    public RenderedExport render(ExportTask task) {
        ExportFormat format = ExportFormat.parse(task.getFormat());
        String generatedAt = TIME.format(Instant.now());
        String sourceId = task.getSourceId() == null ? "" : String.valueOf(task.getSourceId());
        String fileName = task.getSourceType().toLowerCase() + "-"
                + (sourceId.isEmpty() ? "all" : sourceId) + "-"
                + FILE_TIME.format(Instant.now()) + "." + format.extension();

        if (ExportSourceType.AUDIT_LOG.name().equals(task.getSourceType())) {
            if (format != ExportFormat.CSV) {
                throw BizException.paramInvalid("AUDIT_LOG only supports CSV");
            }
            return new RenderedExport(renderAuditCsv(task), fileName);
        }

        StringBuilder sb = new StringBuilder();
        if (format == ExportFormat.CSV) {
            sb.append("sourceType,sourceId,format,generatedAt\n");
            sb.append(task.getSourceType()).append(',')
                    .append(sourceId).append(',')
                    .append(task.getFormat()).append(',')
                    .append(generatedAt).append('\n');
        } else {
            sb.append("御助手导出文件（占位内容）\n");
            sb.append("sourceType: ").append(task.getSourceType()).append('\n');
            sb.append("sourceId: ").append(sourceId).append('\n');
            sb.append("format: ").append(task.getFormat()).append('\n');
            sb.append("generatedAt(UTC): ").append(generatedAt).append('\n');
        }
        return new RenderedExport(sb.toString().getBytes(StandardCharsets.UTF_8), fileName);
    }

    /**
     * 审计日志 CSV：按 14.4 options（同 15.7 查询条件）过滤当前租户的 audit_log。
     * 只输出审计字段，不包含提示词、模型原始输出与密钥；客户端 IP 脱敏。
     */
    private byte[] renderAuditCsv(ExportTask task) {
        if (task.getTenantId() == null) {
            throw BizException.paramInvalid("tenantId is required for audit export");
        }
        Map<String, Object> options = parseOptions(task.getOptions());
        String traceId = text(options, "traceId");
        String action = text(options, "action");
        String resourceType = text(options, "resourceType");
        String result = text(options, "result");
        if (!result.isEmpty() && !"SUCCESS".equals(result) && !"FAILED".equals(result)) {
            throw BizException.paramInvalid("invalid audit result: " + result);
        }
        Long taskId = parseId(text(options, "taskId"), "taskId");
        Long userId = parseId(text(options, "userId"), "userId");
        OffsetDateTime start = parseTime(text(options, "startTime"), "startTime");
        OffsetDateTime end = parseTime(text(options, "endTime"), "endTime");
        if (start != null && end != null) {
            if (end.isBefore(start)) {
                throw BizException.paramInvalid("endTime must not be earlier than startTime");
            }
            if (Duration.between(start, end).toDays() > MAX_RANGE_DAYS) {
                throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                        "audit time range must be within " + MAX_RANGE_DAYS + " days");
            }
        }

        LambdaQueryWrapper<AuditLog> wrapper = new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getTenantId, task.getTenantId())
                .eq(!traceId.isEmpty(), AuditLog::getTraceId, traceId)
                .eq(taskId != null, AuditLog::getTaskId, taskId)
                .eq(userId != null, AuditLog::getUserId, userId)
                .eq(!action.isEmpty(), AuditLog::getAction, action)
                .eq(!resourceType.isEmpty(), AuditLog::getResourceType, resourceType)
                .eq(!result.isEmpty(), AuditLog::getResult, result)
                .ge(start != null, AuditLog::getOccurredAt, start)
                .le(end != null, AuditLog::getOccurredAt, end)
                .orderByDesc(AuditLog::getOccurredAt)
                .orderByDesc(AuditLog::getId)
                .last("LIMIT " + (MAX_ROWS + 1));
        List<AuditLog> rows = auditLogMapper.selectList(wrapper);
        if (rows == null) {
            rows = List.of();
        }
        if (rows.size() > MAX_ROWS) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "audit export exceeds " + MAX_ROWS + " rows, narrow the filters");
        }

        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append(AUDIT_CSV_HEADER).append("\r\n");
        for (AuditLog a : rows) {
            appendRow(sb,
                    a.getId() == null ? "" : String.valueOf(a.getId()),
                    a.getOccurredAt() == null ? "" : TIME.format(a.getOccurredAt()),
                    a.getUserName() == null ? (a.getUserId() == null ? "" : String.valueOf(a.getUserId())) : a.getUserName(),
                    joinRoles(a.getRoleCodes()),
                    truncate(a.getActorType()),
                    truncate(a.getAction()),
                    truncate(a.getResourceType()),
                    truncate(a.getResourceId()),
                    truncate(a.getResult()),
                    truncate(a.getErrorCode()),
                    truncate(a.getErrorMessage()),
                    truncate(a.getTraceId()),
                    a.getTaskId() == null ? "" : String.valueOf(a.getTaskId()),
                    truncate(a.getAgentCode()),
                    truncate(a.getToolName()),
                    truncate(a.getParamsDigest()),
                    truncate(a.getResultDigest()),
                    a.getConfirmUserId() == null ? "" : String.valueOf(a.getConfirmUserId()),
                    a.getConfirmAt() == null ? "" : TIME.format(a.getConfirmAt()),
                    maskIp(a.getClientIp()));
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private Map<String, Object> parseOptions(String optionsJson) {
        if (optionsJson == null || optionsJson.isBlank() || "{}".equals(optionsJson.trim())) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(optionsJson, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            throw BizException.paramInvalid("options is not valid JSON object");
        }
    }

    private static String text(Map<String, Object> options, String key) {
        Object v = options.get(key);
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static Long parseId(String value, String field) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw BizException.paramInvalid(field + " must be a numeric string");
        }
    }

    private static OffsetDateTime parseTime(String value, String field) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value, OPTION_TIME).atOffset(ZoneOffset.UTC);
        } catch (Exception e) {
            throw BizException.paramInvalid("invalid " + field + " (expected yyyy-MM-dd HH:mm:ss)");
        }
    }

    private String joinRoles(String roleCodesJson) {
        if (roleCodesJson == null || roleCodesJson.isBlank()) {
            return "";
        }
        try {
            List<String> roles = objectMapper.readValue(roleCodesJson, new TypeReference<List<String>>() {
            });
            return String.join("|", roles);
        } catch (Exception e) {
            return roleCodesJson;
        }
    }

    private static void appendRow(StringBuilder sb, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(csvCell(cells[i]));
        }
        sb.append("\r\n");
    }

    /** 统一加引号转义；去掉换行并对公式注入前缀做防呆。 */
    private static String csvCell(String raw) {
        String v = raw == null ? "" : raw;
        v = v.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ');
        if (!v.isEmpty()) {
            char c = v.charAt(0);
            if (c == '=' || c == '+' || c == '-' || c == '@' || c == '\t') {
                v = "'" + v;
            }
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        String v = value.trim();
        return v.length() <= MAX_TEXT_LENGTH ? v : v.substring(0, MAX_TEXT_LENGTH);
    }

    /** 客户端 IP 脱敏：IPv4 保留前两段，IPv6 仅保留前两组。 */
    private static String maskIp(String ip) {
        if (ip == null || ip.isBlank()) {
            return "";
        }
        String s = ip.trim();
        if (s.contains(":")) {
            String[] parts = s.split(":");
            StringBuilder kept = new StringBuilder();
            int count = 0;
            for (String p : parts) {
                if (p.isEmpty()) {
                    continue;
                }
                if (count > 0) {
                    kept.append(':');
                }
                kept.append(p);
                if (++count == 2) {
                    break;
                }
            }
            return count == 0 ? "***" : kept + "::*";
        }
        String[] parts = s.split("\\.");
        if (parts.length == 4) {
            return parts[0] + "." + parts[1] + ".*.*";
        }
        return "***";
    }
}
