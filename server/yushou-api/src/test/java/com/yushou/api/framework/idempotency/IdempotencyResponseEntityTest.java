package com.yushou.api.framework.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ApiResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

/** 202 异步受理接口（ResponseEntity<ApiResponse>）的幂等重放：保留原状态码。 */
class IdempotencyResponseEntityTest {

    private static final String KEY = "idem-key-202-1234567890ab";

    static class InMemoryStore implements IdempotencyStore {
        final Map<String, String> cache = new ConcurrentHashMap<>();

        @Override
        public String get(String key) {
            return cache.get(key);
        }

        @Override
        public void put(String key, String value, Duration ttl) {
            cache.put(key, value);
        }

        @Override
        public boolean tryLock(String lockKey, Duration ttl) {
            return true;
        }

        @Override
        public void unlock(String lockKey) {
        }
    }

    public static class AsyncService {
        int calls = 0;

        @Idempotent
        public ResponseEntity<ApiResponse<Map<String, Object>>> accept(String name) {
            calls++;
            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .body(ApiResponse.ok(Map.of("name", name, "call", calls)));
        }
    }

    private AsyncService proxy;
    private AsyncService target;

    @BeforeEach
    void setUp() {
        target = new AsyncService();
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new IdempotencyAspect(new InMemoryStore(), new ObjectMapper()));
        proxy = factory.getProxy();
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletResponse bindRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/tasks");
        request.addHeader(IdempotencyAspect.HEADER, KEY);
        MockHttpServletResponse response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));
        return response;
    }

    @Test
    @SuppressWarnings("unchecked")
    void replayKeepsAcceptedStatusAndCachedBody() {
        bindRequest();
        ResponseEntity<ApiResponse<Map<String, Object>>> first = proxy.accept("t");
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        MockHttpServletResponse replayResponse = bindRequest();
        ResponseEntity<ApiResponse<Map<String, Object>>> second = proxy.accept("t");
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(second.getBody()).isNotNull();
        assertThat(second.getBody().getData()).containsEntry("call", 1);
        assertThat(replayResponse.getHeader(IdempotencyAspect.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(target.calls).isEqualTo(1);
    }
}
