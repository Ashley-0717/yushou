package com.yushou.api.modules.feishu.tools;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 16.2 工具注册表：13 个工具 + 1 个审批占位，V1.0 启用 11 个，网关契约字段完整。 */
class FeishuToolRegistryTest {

    private FeishuToolAdapter adapter(String... names) {
        FeishuToolAdapter adapter = mock(FeishuToolAdapter.class);
        when(adapter.names()).thenReturn(Set.of(names));
        return adapter;
    }

    @Test
    void registryExposesDefinitionsAdaptersAndGatewayContract() {
        FeishuToolAdapter contact = adapter("feishu_contact_search_user");
        FeishuToolRegistry registry = new FeishuToolRegistry(List.of(contact));

        assertThat(registry.definitions()).hasSize(14);
        assertThat(registry.countEnabled()).isEqualTo(11);
        assertThat(registry.registrationContract()).hasSize(11);
        assertThat(registry.fullContract()).hasSize(14);
        assertThat(registry.adapter("feishu_contact_search_user")).isSameAs(contact);
        assertThat(registry.adapter("feishu_approval_*")).isNull();

        FeishuToolDefinition freebusy = registry.find("feishu_calendar_list_freebusy");
        assertThat(freebusy.riskLevel()).isEqualTo("READ");
        assertThat(freebusy.requiresConfirmation()).isFalse();
        assertThat(freebusy.defaultTimeoutMs()).isEqualTo(5_000L);

        Map<String, Object> contract = registry.registrationContract().stream()
                .filter(c -> "feishu_im_send_card".equals(c.get("toolName"))).findFirst().orElseThrow();
        assertThat(contract.get("connectorCode")).isEqualTo("FEISHU");
        assertThat(contract.get("riskLevel")).isEqualTo("WRITE_SENSITIVE");
        assertThat(contract.get("requiresConfirmation")).isEqualTo(true);
        assertThat(contract.get("timeoutMs")).isEqualTo(10_000L);
        assertThat(String.valueOf(contract.get("inputSchema"))).contains("idempotencyKey");
    }

    @Test
    void approvalPlaceholderIsV11OnlyAndDisabled() {
        FeishuToolRegistry registry = new FeishuToolRegistry(List.of());
        FeishuToolDefinition approval = registry.find("feishu_approval_*");
        assertThat(approval.enabled()).isFalse();
        assertThat(approval.requiresConfirmation()).isTrue();
        assertThat(approval.description()).contains("V1.0 不实现");
        assertThat(registry.registrationContract().stream()
                .anyMatch(c -> "feishu_approval_*".equals(c.get("toolName")))).isFalse();
    }

    @Test
    void unknownOrDuplicatedAdapterRegistrationIsRejected() {
        assertThatThrownBy(() -> new FeishuToolRegistry(List.of(adapter("unknown_tool"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("unknown tool");
        assertThatThrownBy(() -> new FeishuToolRegistry(List.of(
                adapter("feishu_contact_search_user"), adapter("feishu_contact_search_user"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("duplicated");
    }
}
