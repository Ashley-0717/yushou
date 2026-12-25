package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.FeishuProperties;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort;
import com.yushou.api.modules.feishu.port.FeishuContactPort;
import com.yushou.api.modules.feishu.port.FeishuDocsPort;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort;
import com.yushou.api.modules.feishu.port.FeishuTaskPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

/**
 * 6.1 真实飞书 6 个业务端口适配器注册（双模式开关：{@code yushou.feishu.mock-enabled}）。
 *
 * <p>开关语义（见任务清单 WP4 4.5 / 接口文档 API-Q2）：</p>
 * <ul>
 *   <li>{@code mock-enabled=false}（缺省，生产默认）：本配置生效，注册 {@link FeishuOpenApiClient}
 *       与 6 个真实端口适配器；{@code B3PortStubAutoConfiguration} 的占位实现因
 *       {@code @ConditionalOnMissingBean} 自动失效；</li>
 *   <li>{@code mock-enabled=true}：本配置整体不生效，由 {@code MockFeishuPortConfiguration} 注册内存 Mock。</li>
 * </ul>
 *
 * <p>真实适配器均只依赖 {@link FeishuProperties}（appId/appSecret/apiBaseUrl/calendarId），
 * 凭证缺失或接口异常按 C0201/C0202 抛出，不伪造成功。云文档上传的字节来源通过可选 SPI
 * {@link FeishuFileContentProvider} 注入，未提供时 {@code uploadFile} 快速失败 C0201。</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "yushou.feishu", name = "mock-enabled", havingValue = "false", matchIfMissing = true)
public class FeishuRealPortConfiguration {

    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration WRITE_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    @ConditionalOnMissingBean
    public FeishuTenantTokenProvider feishuTenantTokenProvider(FeishuProperties properties,
                                                               ObjectMapper objectMapper) {
        return new FeishuTenantTokenProvider(properties.getApiBaseUrl(), properties.getAppId(),
                properties.getAppSecret(), objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).build(), Clock.systemUTC(), READ_TIMEOUT);
    }

    @Bean
    @ConditionalOnMissingBean
    public FeishuOpenApiClient feishuOpenApiClient(FeishuProperties properties,
                                                   FeishuTenantTokenProvider tokenProvider,
                                                   ObjectMapper objectMapper) {
        return new FeishuOpenApiClient(properties.getApiBaseUrl(), tokenProvider, objectMapper,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
                READ_TIMEOUT, WRITE_TIMEOUT);
    }

    @Bean
    @ConditionalOnMissingBean(FeishuCalendarPort.class)
    public FeishuCalendarPort realFeishuCalendarPort(FeishuOpenApiClient client, FeishuProperties properties) {
        return new RealFeishuCalendarPort(client, properties.getCalendarId());
    }

    @Bean
    @ConditionalOnMissingBean(FeishuTaskPort.class)
    public FeishuTaskPort realFeishuTaskPort(FeishuOpenApiClient client) {
        return new RealFeishuTaskPort(client);
    }

    @Bean
    @ConditionalOnMissingBean(FeishuImPort.class)
    public FeishuImPort realFeishuImPort(FeishuOpenApiClient client, ObjectMapper objectMapper) {
        return new RealFeishuImPort(client, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(FeishuMinutesPort.class)
    public FeishuMinutesPort realFeishuMinutesPort(FeishuOpenApiClient client) {
        return new RealFeishuMinutesPort(client);
    }

    @Bean
    @ConditionalOnMissingBean(FeishuContactPort.class)
    public FeishuContactPort realFeishuContactPort(FeishuOpenApiClient client) {
        return new RealFeishuContactPort(client);
    }

    @Bean
    @ConditionalOnMissingBean(FeishuDocsPort.class)
    public FeishuDocsPort realFeishuDocsPort(FeishuOpenApiClient client,
                                             ObjectProvider<FeishuFileContentProvider> contentProvider) {
        return new RealFeishuDocsPort(client, contentProvider.getIfAvailable());
    }
}
