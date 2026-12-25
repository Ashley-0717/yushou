package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.FeishuProperties;
import com.yushou.api.modules.common.config.B3PortStubAutoConfiguration;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort;
import com.yushou.api.modules.feishu.port.FeishuContactPort;
import com.yushou.api.modules.feishu.port.FeishuDocsPort;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort;
import com.yushou.api.modules.feishu.port.FeishuTaskPort;
import com.yushou.api.modules.feishu.port.MockFeishuPortConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 6.1 双模式装配单测：默认（mock-enabled=false/缺省）注册真实适配器且覆盖 stub 占位；
 * mock-enabled=true 时注册 Mock 适配器、真实适配器不生效。
 */
class FeishuRealPortConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(B3PortStubAutoConfiguration.class))
            .withUserConfiguration(FeishuRealPortConfiguration.class, MockFeishuPortConfiguration.class)
            .withBean(FeishuProperties.class, () -> {
                FeishuProperties props = new FeishuProperties();
                props.setAppId("cli_stub");
                props.setAppSecret("secret_stub");
                props.setApiBaseUrl("http://127.0.0.1:1");
                return props;
            })
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void defaultModeRegistersAllSixRealAdaptersAndReplacesStub() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(FeishuCalendarPort.class)).isInstanceOf(RealFeishuCalendarPort.class);
            assertThat(context.getBean(FeishuTaskPort.class)).isInstanceOf(RealFeishuTaskPort.class);
            assertThat(context.getBean(FeishuImPort.class)).isInstanceOf(RealFeishuImPort.class);
            assertThat(context.getBean(FeishuMinutesPort.class)).isInstanceOf(RealFeishuMinutesPort.class);
            assertThat(context.getBean(FeishuContactPort.class)).isInstanceOf(RealFeishuContactPort.class);
            assertThat(context.getBean(FeishuDocsPort.class)).isInstanceOf(RealFeishuDocsPort.class);
            assertThat(context).hasSingleBean(FeishuOpenApiClient.class);
        });
    }

    @Test
    void mockEnabledModeRegistersMockAdaptersAndBacksOffRealConfiguration() {
        runner.withPropertyValues("yushou.feishu.mock-enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(FeishuCalendarPort.class)).isNotInstanceOf(RealFeishuCalendarPort.class);
            assertThat(context.getBean(FeishuTaskPort.class)).isNotInstanceOf(RealFeishuTaskPort.class);
            assertThat(context.getBean(FeishuImPort.class)).isNotInstanceOf(RealFeishuImPort.class);
            assertThat(context.getBean(FeishuMinutesPort.class)).isNotInstanceOf(RealFeishuMinutesPort.class);
            assertThat(context.getBean(FeishuContactPort.class)).isNotInstanceOf(RealFeishuContactPort.class);
            assertThat(context.getBean(FeishuDocsPort.class)).isNotInstanceOf(RealFeishuDocsPort.class);
            assertThat(context).doesNotHaveBean(FeishuOpenApiClient.class);
        });
    }
}
