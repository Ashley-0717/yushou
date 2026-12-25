package com.yushou.api.modules.feishu.tools;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 16.2 工具注册表：B3 交付给 B2 工具网关的注册契约（名称、用途、JSON Schema、风险/确认、超时）。
 *
 * <p>网关负责 OBO 身份/租户注入、功能权限与数据范围复检、限流；B3 侧由
 * {@link FeishuToolInvoker} 负责 Schema 校验、requiresConfirmation 门控、超时、幂等读重试与 tool_call 审计。</p>
 */
@Component
public class FeishuToolRegistry {

    private final Map<String, FeishuToolDefinition> definitions = new LinkedHashMap<>();
    private final Map<String, FeishuToolAdapter> adapters = new LinkedHashMap<>();

    public FeishuToolRegistry(List<FeishuToolAdapter> toolAdapters) {
        FeishuToolSchemas.definitions().forEach(d -> definitions.put(d.name(), d));
        for (FeishuToolAdapter adapter : toolAdapters) {
            for (String name : adapter.names()) {
                if (!definitions.containsKey(name)) {
                    throw new IllegalStateException("tool adapter registered for unknown tool: " + name);
                }
                if (adapters.putIfAbsent(name, adapter) != null) {
                    throw new IllegalStateException("duplicated tool adapter: " + name);
                }
            }
        }
    }

    public FeishuToolDefinition find(String name) {
        return name == null ? null : definitions.get(name);
    }

    public FeishuToolAdapter adapter(String name) {
        return name == null ? null : adapters.get(name);
    }

    /** 全部定义（含 V1.1 契约占位），供注册契约输出与测试核对。 */
    public List<FeishuToolDefinition> definitions() {
        return List.copyOf(definitions.values());
    }

    /** V1.0 注册给 B2 网关的工具契约（enabled=true）。 */
    public List<Map<String, Object>> registrationContract() {
        return definitions.values().stream().filter(FeishuToolDefinition::enabled).map(this::contract).toList();
    }

    /** 全量契约（含 V1.1 占位，标注 enabled），供 B2 对齐第十七章方向。 */
    public List<Map<String, Object>> fullContract() {
        return definitions.values().stream().map(this::contract).toList();
    }

    public long countEnabled() {
        return definitions.values().stream().filter(FeishuToolDefinition::enabled).count();
    }

    private Map<String, Object> contract(FeishuToolDefinition d) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("toolName", d.name());
        item.put("displayName", d.displayName());
        item.put("description", d.description());
        item.put("connectorCode", "FEISHU");
        item.put("riskLevel", d.riskLevel());
        item.put("requiresConfirmation", d.requiresConfirmation());
        item.put("enabled", d.enabled());
        item.put("inputSchema", d.inputSchema());
        item.put("timeoutMs", d.defaultTimeoutMs());
        return item;
    }
}
