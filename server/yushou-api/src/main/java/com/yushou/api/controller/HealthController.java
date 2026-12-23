package com.yushou.api.controller;

import com.yushou.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 健康检查与依赖连通性探测。M1 用于验证 PG/Redis 是否接通。
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class HealthController {

    private final DataSource dataSource;
    private final StringRedisTemplate redisTemplate;

    @GetMapping("/health")
    public ApiResponse<Map<String, Object>> health() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("service", "yushou-api");
        data.put("status", "UP");
        return ApiResponse.ok(data);
    }

    @GetMapping("/health/deps")
    public ApiResponse<Map<String, Object>> deps() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        try (Connection conn = dataSource.getConnection()) {
            data.put("postgres", conn.isValid(2) ? "UP" : "DOWN");
        }
        try {
            data.put("redis", "PONG".equals(redisTemplate.getConnectionFactory()
                    .getConnection().ping()) ? "UP" : "DOWN");
        } catch (Exception e) {
            data.put("redis", "DOWN: " + e.getMessage());
        }
        return ApiResponse.ok(data);
    }
}
