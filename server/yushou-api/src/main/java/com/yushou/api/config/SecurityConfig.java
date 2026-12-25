package com.yushou.api.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * M1 脚手架阶段放开全部接口，便于联调。
 * 跨域来源由 {@link CorsProperties}（yushou.cors.allowed-origins）配置：
 * 本地 localhost/127.0.0.1 任意端口 + 生产域名（yushou.yanlei.fun）。
 * TODO(M1): 接入飞书 OIDC 后改为 JWT 认证 + 按角色鉴权，参见需求分析书表7-2。
 */
@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final CorsProperties corsProperties;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, CorsConfigurationSource corsConfigurationSource)
            throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // /api/auth/**：登录与 OIDC 回调；/api/health/**：健康检查；
                        // /api/webhooks/**：飞书事件订阅与卡片回调，不走用户 JWT，由 16.1 的验签/解密保证来源可信
                        .requestMatchers("/api/auth/**", "/api/health/**", "/api/webhooks/**").permitAll()
                        .anyRequest().permitAll()); // TODO(M1): 其余接口接入 JWT 鉴权（webhook 由飞书验签负责）
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOriginPatterns(corsProperties.getAllowedOrigins());
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));
        cfg.setAllowedHeaders(List.of("*"));
        cfg.setExposedHeaders(List.of("X-Trace-Id", "X-API-Version", "Idempotency-Replayed"));
        cfg.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}
