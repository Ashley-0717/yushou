package com.yushou.api.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityConfigTest {

    @Test
    void productionAndLocalOriginsAllowedOtherOriginsRejected() {
        CorsProperties properties = new CorsProperties();
        CorsConfiguration cfg = (CorsConfiguration) new SecurityConfig(properties)
                .corsConfigurationSource()
                .getCorsConfiguration(new MockHttpServletRequest("OPTIONS", "/api/chat/stream"));
        assertThat(cfg).isNotNull();
        assertThat(cfg.checkOrigin("https://yushou.yanlei.fun")).isEqualTo("https://yushou.yanlei.fun");
        assertThat(cfg.checkOrigin("https://yushou.lingsan.top")).isEqualTo("https://yushou.lingsan.top");
        assertThat(cfg.checkOrigin("http://localhost:5173")).isEqualTo("http://localhost:5173");
        assertThat(cfg.checkOrigin("https://evil.example.com")).isNull();
        assertThat(cfg.getExposedHeaders()).contains("X-Trace-Id", "Idempotency-Replayed");
        assertThat(cfg.getAllowedMethods()).contains("OPTIONS", "POST");
    }

    @Test
    void originsCanBeOverriddenByConfiguration() {
        CorsProperties properties = new CorsProperties();
        properties.setAllowedOrigins(List.of("https://custom.example.com"));
        CorsConfiguration cfg = (CorsConfiguration) new SecurityConfig(properties)
                .corsConfigurationSource()
                .getCorsConfiguration(new MockHttpServletRequest("OPTIONS", "/api/chat"));
        assertThat(cfg.checkOrigin("https://custom.example.com")).isEqualTo("https://custom.example.com");
        assertThat(cfg.checkOrigin("https://yushou.yanlei.fun")).isNull();
    }
}
