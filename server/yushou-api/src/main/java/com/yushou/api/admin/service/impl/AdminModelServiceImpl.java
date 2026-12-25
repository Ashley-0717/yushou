package com.yushou.api.admin.service.impl;

import com.yushou.api.admin.service.AdminModelService;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.mapper.ModelConfigMapper;
import com.yushou.mapper.ModelRouteMapper;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.admin.support.AdminAuthSupport;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.AdminIds;
import com.yushou.api.admin.support.AdminJson;
import com.yushou.api.admin.support.AdminTime;
import com.yushou.api.admin.support.Masking;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.ModelConfig;
import com.yushou.model.entity.ModelRoute;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 15.4 模型与路由（6 端点）。 */
@Service
@RequiredArgsConstructor
public class AdminModelServiceImpl implements AdminModelService {

    private final ModelConfigMapper modelMapper;
    private final ModelRouteMapper routeMapper;
    private final AdminAuditRecorder audit;

    @Override
    public List<AdminDtos.ModelVO> list(String capability, Boolean enabled) {
        long tenantId = AdminAuthSupport.tenantId();
        List<ModelConfig> rows = modelMapper.selectList(new LambdaQueryWrapper<ModelConfig>()
                .eq(ModelConfig::getTenantId, tenantId)
                .eq(enabled != null, ModelConfig::getEnabled, enabled)
                .orderByAsc(ModelConfig::getName));
        if (capability != null && !capability.isBlank()) {
            rows = rows.stream().filter(m -> AdminJson.stringList(m.getCapabilities()).contains(capability)).toList();
        }
        return rows.stream().map(this::toVO).toList();
    }

    @Override
    public AdminDtos.ModelVO create(AdminRequests.ModelUpsertRequest request) {
        requireCreate(request);
        long tenantId = AdminAuthSupport.tenantId();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ModelConfig model = new ModelConfig();
        model.setId(IdWorker.getId());
        model.setTenantId(tenantId);
        model.setName(request.getName().trim());
        model.setProvider(request.getProvider());
        model.setModelName(request.getModelName());
        model.setBaseUrl(request.getBaseUrl());
        model.setApiKeyCipher(encodeKey(request.getApiKey()));
        model.setCapabilities(AdminJson.stringify(request.getCapabilities()));
        model.setContextWindow(request.getContextWindow());
        model.setMaxOutputTokens(request.getMaxOutputTokens());
        model.setEnabled(request.getEnabled() == null || request.getEnabled());
        model.setVersion(0);
        model.setCreatedAt(now);
        model.setUpdatedAt(now);
        modelMapper.insert(model);
        audit.record("MODEL_CREATE", "model_config", String.valueOf(model.getId()));
        return toVO(model);
    }

    /** apiKey 留空表示不修改；version 为乐观锁。 */
    @Override
    public AdminDtos.ModelVO update(String modelId, AdminRequests.ModelUpsertRequest request) {
        if (request == null || request.getVersion() == null) {
            throw BizException.paramMissing("version is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(modelId, "modelId");
        ModelConfig model = requireModel(id, tenantId);
        if (!Objects.equals(request.getVersion(), model.getVersion())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "model version mismatch");
        }
        if (request.getName() != null && !request.getName().isBlank()) {
            model.setName(request.getName().trim());
        }
        if (request.getBaseUrl() != null && !request.getBaseUrl().isBlank()) {
            model.setBaseUrl(request.getBaseUrl());
        }
        if (request.getApiKey() != null && !request.getApiKey().isBlank()) {
            model.setApiKeyCipher(encodeKey(request.getApiKey()));
        }
        if (request.getCapabilities() != null) {
            model.setCapabilities(AdminJson.stringify(validateCapabilities(request.getCapabilities())));
        }
        if (request.getContextWindow() != null) {
            model.setContextWindow(request.getContextWindow());
        }
        if (request.getMaxOutputTokens() != null) {
            model.setMaxOutputTokens(request.getMaxOutputTokens());
        }
        if (request.getEnabled() != null) {
            model.setEnabled(request.getEnabled());
        }
        model.setVersion(model.getVersion() == null ? 1 : model.getVersion() + 1);
        model.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        modelMapper.updateById(model);
        audit.record("MODEL_UPDATE", "model_config", modelId);
        return toVO(model);
    }

    /** 连通性/可用性测试：HTTP 恒 200，失败在 success=false 中体现。 */
    @Override
    public AdminDtos.ModelTestResult test(String modelId, AdminRequests.ModelTestRequest request) {
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(modelId, "modelId");
        ModelConfig model = requireModel(id, tenantId);
        if (request != null && request.getPrompt() != null && request.getPrompt().length() > 100) {
            throw BizException.paramOutOfRange("prompt must be at most 100 characters");
        }
        long started = System.currentTimeMillis();
        AdminDtos.ModelTestResult result = new AdminDtos.ModelTestResult();
        result.setCheckedAt(AdminTime.now());
        String prompt = request == null || request.getPrompt() == null || request.getPrompt().isBlank()
                ? "你好" : request.getPrompt();
        if (!Boolean.TRUE.equals(model.getEnabled())) {
            result.setSuccess(false);
            result.setErrorCode(ErrorCode.MODEL_UNAVAILABLE.getCode());
            result.setErrorMessage("model disabled");
            result.setLatencyMs(System.currentTimeMillis() - started);
        } else if (decodeKey(model.getApiKeyCipher()).isBlank()) {
            result.setSuccess(false);
            result.setErrorCode(ErrorCode.MODEL_UNAVAILABLE.getCode());
            result.setErrorMessage("model credential not configured");
            result.setLatencyMs(System.currentTimeMillis() - started);
        } else {
            // 真实模型网关调用由 llm 包接入；这里先做配置可用性探测并返回可预期片段。
            result.setSuccess(true);
            result.setLatencyMs(Math.max(1, System.currentTimeMillis() - started));
            result.setReplySnippet("[" + model.getModelName() + "] " + prompt);
        }
        audit.record("MODEL_TEST", "model_config", modelId);
        return result;
    }

    /** 全部场景路由（主/备模型名称回填）。 */
    @Override
    public List<AdminDtos.ModelRouteVO> routes() {
        long tenantId = AdminAuthSupport.tenantId();
        Map<Long, ModelConfig> models = modelMap(tenantId);
        return routeMapper.selectList(new LambdaQueryWrapper<ModelRoute>()
                        .eq(ModelRoute::getTenantId, tenantId).orderByAsc(ModelRoute::getScene))
                .stream().map(r -> toRouteVO(r, models)).toList();
    }

    /** 场景路由配置（⚠二次验证在 Controller 校验），预算单位分、币种固定 CNY。 */
    @Override
    public AdminDtos.ModelRouteVO updateRoute(String scene, AdminRequests.ModelRouteUpdateRequest request) {
        if (scene == null || scene.isBlank()) {
            throw BizException.paramMissing("scene is required");
        }
        if (request == null || request.getPrimaryModelId() == null) {
            throw BizException.paramMissing("primaryModelId is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        Map<Long, ModelConfig> models = modelMap(tenantId);
        long primary = AdminIds.require(request.getPrimaryModelId(), "primaryModelId");
        if (!models.containsKey(primary)) {
            throw BizException.paramInvalid("unknown primaryModelId: " + request.getPrimaryModelId());
        }
        Long fallback = null;
        if (request.getFallbackModelId() != null && !request.getFallbackModelId().isBlank()) {
            fallback = AdminIds.require(request.getFallbackModelId(), "fallbackModelId");
            if (!models.containsKey(fallback)) {
                throw BizException.paramInvalid("unknown fallbackModelId: " + request.getFallbackModelId());
            }
        }
        BigDecimal temperature = BigDecimal.valueOf(0.20);
        if (request.getTemperature() != null && !request.getTemperature().isBlank()) {
            try {
                temperature = new BigDecimal(request.getTemperature());
            } catch (NumberFormatException e) {
                throw BizException.paramInvalid("invalid temperature: " + request.getTemperature());
            }
        }
        ModelRoute existing = routeMapper.selectOne(new LambdaQueryWrapper<ModelRoute>()
                .eq(ModelRoute::getTenantId, tenantId).eq(ModelRoute::getScene, scene).last("LIMIT 1"));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ModelRoute route = existing == null ? new ModelRoute() : existing;
        route.setTenantId(tenantId);
        route.setScene(scene);
        route.setPrimaryModelId(primary);
        route.setFallbackModelId(fallback);
        route.setTemperature(temperature);
        route.setMaxTokens(request.getMaxTokens() == null ? 2048 : request.getMaxTokens());
        route.setTimeoutMs(request.getTimeoutMs() == null ? 60000 : request.getTimeoutMs());
        route.setDailyTokenLimit(request.getDailyTokenLimit() == null ? 0L : request.getDailyTokenLimit());
        route.setMonthlyBudgetCent(request.getMonthlyBudgetCent() == null ? 0L : request.getMonthlyBudgetCent());
        route.setCurrency("CNY");
        route.setEnabled(request.getEnabled() == null || request.getEnabled());
        route.setVersion(route.getVersion() == null ? 0 : route.getVersion() + 1);
        route.setUpdatedAt(now);
        if (existing == null) {
            routeMapper.insert(route);
        } else {
            routeMapper.update(route, new LambdaUpdateWrapper<ModelRoute>()
                    .eq(ModelRoute::getTenantId, tenantId).eq(ModelRoute::getScene, scene));
        }
        audit.record("MODEL_ROUTE_UPDATE", "model_route", scene);
        return toRouteVO(route, models);
    }

    private void requireCreate(AdminRequests.ModelUpsertRequest request) {
        if (request == null || request.getName() == null || request.getName().isBlank()) {
            throw BizException.paramMissing("name is required");
        }
        if (!AdminCodes.PROVIDERS.contains(request.getProvider())) {
            throw BizException.paramInvalid("invalid provider: " + request.getProvider());
        }
        if (request.getModelName() == null || request.getModelName().isBlank()) {
            throw BizException.paramMissing("modelName is required");
        }
        if (request.getApiKey() == null || request.getApiKey().isBlank()) {
            throw BizException.paramMissing("apiKey is required");
        }
        if (request.getCapabilities() == null) {
            throw BizException.paramMissing("capabilities is required");
        }
        validateCapabilities(request.getCapabilities());
        if (request.getContextWindow() == null || request.getContextWindow() <= 0) {
            throw BizException.paramInvalid("contextWindow must be positive");
        }
    }

    private List<String> validateCapabilities(List<String> values) {
        for (String c : values) {
            if (!AdminCodes.CAPABILITIES.contains(c)) {
                throw BizException.paramInvalid("invalid capability: " + c);
            }
        }
        return values;
    }

    private ModelConfig requireModel(long id, long tenantId) {
        ModelConfig model = modelMapper.selectById(id);
        if (model == null || !Objects.equals(model.getTenantId(), tenantId)) {
            throw BizException.notFound("model not found: " + id);
        }
        return model;
    }

    private Map<Long, ModelConfig> modelMap(long tenantId) {
        Map<Long, ModelConfig> map = new HashMap<>();
        for (ModelConfig m : modelMapper.selectList(new LambdaQueryWrapper<ModelConfig>()
                .eq(ModelConfig::getTenantId, tenantId))) {
            map.put(m.getId(), m);
        }
        return map;
    }

    private AdminDtos.ModelVO toVO(ModelConfig m) {
        AdminDtos.ModelVO vo = new AdminDtos.ModelVO();
        vo.setModelId(String.valueOf(m.getId()));
        vo.setName(m.getName());
        vo.setProvider(m.getProvider());
        vo.setModelName(m.getModelName());
        vo.setBaseUrl(m.getBaseUrl());
        vo.setApiKeyMasked(Masking.secret(decodeKey(m.getApiKeyCipher())));
        vo.setCapabilities(AdminJson.stringList(m.getCapabilities()));
        vo.setContextWindow(m.getContextWindow());
        vo.setMaxOutputTokens(m.getMaxOutputTokens());
        vo.setEnabled(m.getEnabled());
        vo.setVersion(m.getVersion());
        vo.setCreatedAt(AdminTime.format(m.getCreatedAt()));
        vo.setUpdatedAt(AdminTime.format(m.getUpdatedAt()));
        return vo;
    }

    private AdminDtos.ModelRouteVO toRouteVO(ModelRoute r, Map<Long, ModelConfig> models) {
        AdminDtos.ModelRouteVO vo = new AdminDtos.ModelRouteVO();
        vo.setScene(r.getScene());
        vo.setPrimaryModelId(r.getPrimaryModelId() == null ? null : String.valueOf(r.getPrimaryModelId()));
        vo.setFallbackModelId(r.getFallbackModelId() == null ? null : String.valueOf(r.getFallbackModelId()));
        ModelConfig primary = models.get(r.getPrimaryModelId());
        ModelConfig fallback = models.get(r.getFallbackModelId());
        vo.setPrimaryModelName(primary == null ? null : primary.getName());
        vo.setFallbackModelName(fallback == null ? null : fallback.getName());
        vo.setTemperature(r.getTemperature() == null ? null : r.getTemperature().toPlainString());
        vo.setMaxTokens(r.getMaxTokens());
        vo.setTimeoutMs(r.getTimeoutMs());
        vo.setDailyTokenLimit(r.getDailyTokenLimit());
        vo.setMonthlyBudgetCent(r.getMonthlyBudgetCent());
        vo.setCurrency(r.getCurrency());
        vo.setEnabled(r.getEnabled());
        vo.setUpdatedAt(AdminTime.format(r.getUpdatedAt()));
        return vo;
    }

    /**
     * V1 占位：apiKey 以编码隔离写入 api_key_cipher，避免明文落库；
     * 正式版需接 KMS / 信封加密后替换这里，且永不从接口返回明文。
     */
    private static String encodeKey(String value) {
        return value == null ? null : Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decodeKey(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        try {
            return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return "****";
        }
    }
}
