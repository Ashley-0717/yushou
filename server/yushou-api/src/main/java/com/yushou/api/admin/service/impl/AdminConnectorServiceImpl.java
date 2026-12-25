package com.yushou.api.admin.service.impl;

import com.yushou.api.admin.service.AdminConnectorService;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.mapper.ConnectorMapper;
import com.yushou.mapper.ToolRegistryMapper;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.admin.support.AdminAuthSupport;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.AdminIds;
import com.yushou.api.admin.support.AdminJson;
import com.yushou.api.admin.support.AdminTime;
import com.yushou.api.admin.support.Masking;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.Connector;
import com.yushou.model.entity.ToolRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 15.6 连接器与工具（4 端点）。 */
@Service
@RequiredArgsConstructor
public class AdminConnectorServiceImpl implements AdminConnectorService {

    private final ConnectorMapper connectorMapper;
    private final ToolRegistryMapper toolMapper;
    private final AdminAuditRecorder audit;

    @Override
    public List<AdminDtos.ConnectorVO> list() {
        long tenantId = AdminAuthSupport.tenantId();
        return connectorMapper.selectList(new LambdaQueryWrapper<Connector>()
                        .eq(Connector::getTenantId, tenantId).orderByAsc(Connector::getCode))
                .stream().map(this::toVO).toList();
    }

    /** credential 字段留空表示不修改；新凭据加密写入，响应仅掩码。 */
    @Override
    public AdminDtos.ConnectorVO update(String connectorId, AdminRequests.ConnectorUpdateRequest request) {
        if (request == null || request.getVersion() == null) {
            throw BizException.paramMissing("version is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(connectorId, "connectorId");
        Connector connector = requireConnector(id, tenantId);
        if (!Objects.equals(request.getVersion(), connector.getVersion())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "connector version mismatch");
        }
        if (request.getEnabled() != null) {
            connector.setEnabled(request.getEnabled());
        }
        if (request.getConfig() != null) {
            connector.setConfig(AdminJson.stringify(request.getConfig()));
        }
        if (request.getCredential() != null) {
            Map<String, String> current = decodeCredentials(connector.getCredentialCipher());
            Map<String, String> changed = new LinkedHashMap<>(current);
            request.getCredential().forEach((k, v) -> {
                if (v != null && !v.isBlank()) {
                    changed.put(k, v);
                }
            });
            connector.setCredentialCipher(encodeCredentials(changed));
        }
        if (!Boolean.TRUE.equals(connector.getEnabled())) {
            connector.setStatus("DISABLED");
        } else if ("DISABLED".equals(connector.getStatus())) {
            connector.setStatus("HEALTHY");
        }
        connector.setVersion(connector.getVersion() == null ? 1 : connector.getVersion() + 1);
        connector.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        connectorMapper.updateById(connector);
        audit.record("CONNECTOR_UPDATE", "connector", connectorId);
        return toVO(connector);
    }

    /** 只读健康检查：正式版接 B3 集成层获取 tenant_access_token 的探测结果。 */
    @Override
    public AdminDtos.ConnectorTestResult test(String connectorId) {
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(connectorId, "connectorId");
        Connector connector = requireConnector(id, tenantId);
        long started = System.currentTimeMillis();
        AdminDtos.ConnectorTestResult result = new AdminDtos.ConnectorTestResult();
        result.setCheckedAt(AdminTime.now());
        boolean healthy = Boolean.TRUE.equals(connector.getEnabled())
                && connector.getConfig() != null && !connector.getConfig().isBlank()
                && connector.getCredentialCipher() != null && !connector.getCredentialCipher().isBlank();
        result.setSuccess(healthy);
        result.setLatencyMs(Math.max(1, System.currentTimeMillis() - started));
        result.setMessage(healthy ? "ok" : "connector disabled or not fully configured");
        connector.setStatus(healthy ? "HEALTHY" : "DEGRADED");
        connector.setLastHealthCheckAt(OffsetDateTime.now(ZoneOffset.UTC));
        connectorMapper.updateById(connector);
        audit.record("CONNECTOR_TEST", "connector", connectorId);
        return result;
    }

    /** 已注册工具（inputSchema 为 JSON Schema）。 */
    @Override
    public List<AdminDtos.ToolVO> tools(String connectorCode, String keyword) {
        List<ToolRegistry> rows = toolMapper.selectList(new LambdaQueryWrapper<ToolRegistry>()
                .eq(connectorCode != null && !connectorCode.isBlank(),
                        ToolRegistry::getConnectorCode, connectorCode)
                .orderByAsc(ToolRegistry::getToolName));
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.toLowerCase();
            rows = rows.stream().filter(t ->
                    (t.getToolName() != null && t.getToolName().toLowerCase().contains(kw))
                            || (t.getDisplayName() != null && t.getDisplayName().toLowerCase().contains(kw))
                            || (t.getDescription() != null && t.getDescription().toLowerCase().contains(kw))).toList();
        }
        return rows.stream().map(t -> {
            AdminDtos.ToolVO vo = new AdminDtos.ToolVO();
            vo.setToolName(t.getToolName());
            vo.setDisplayName(t.getDisplayName());
            vo.setDescription(t.getDescription());
            vo.setConnectorCode(t.getConnectorCode());
            vo.setRiskLevel(t.getRiskLevel());
            vo.setRequiresConfirmation(t.getRequiresConfirmation());
            vo.setInputSchema(AdminJson.objectMap(t.getInputSchema()));
            vo.setEnabled(t.getEnabled());
            vo.setUpdatedAt(AdminTime.format(t.getUpdatedAt()));
            return vo;
        }).toList();
    }

    private Connector requireConnector(long id, long tenantId) {
        Connector connector = connectorMapper.selectById(id);
        if (connector == null || !Objects.equals(connector.getTenantId(), tenantId)) {
            throw BizException.notFound("connector not found: " + id);
        }
        return connector;
    }

    private AdminDtos.ConnectorVO toVO(Connector c) {
        AdminDtos.ConnectorVO vo = new AdminDtos.ConnectorVO();
        vo.setConnectorId(String.valueOf(c.getId()));
        vo.setCode(c.getCode());
        vo.setName(c.getName());
        vo.setEnabled(c.getEnabled());
        vo.setConfig(AdminJson.stringMap(c.getConfig()));
        vo.setCredentialMasked(Masking.credentials(decodeCredentials(c.getCredentialCipher())));
        vo.setStatus(c.getStatus() == null ? "DISABLED" : c.getStatus());
        vo.setLastHealthCheckAt(AdminTime.format(c.getLastHealthCheckAt()));
        vo.setVersion(c.getVersion());
        return vo;
    }

    /** V1 占位：凭据以编码隔离写入，正式版接 KMS / 信封加密后替换。 */
    private static String encodeCredentials(Map<String, String> values) {
        return Base64.getEncoder().encodeToString(
                AdminJson.stringify(values).getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> decodeCredentials(String value) {
        if (value == null || value.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            String json = new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
            return AdminJson.stringMap(json);
        } catch (IllegalArgumentException e) {
            return new LinkedHashMap<>();
        }
    }
}
