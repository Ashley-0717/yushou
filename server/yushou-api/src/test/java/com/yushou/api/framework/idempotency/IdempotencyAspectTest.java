package com.yushou.api.framework.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyAspectTest {

    private static final String KEY = "idem-key-1234567890abcdef";

    private InMemoryStore store;
    private DemoService target;
    private DemoService proxy;

    static class InMemoryStore implements IdempotencyStore {
        final Map<String, String> cache = new ConcurrentHashMap<>();
        final Set<String> locks = ConcurrentHashMap.newKeySet();
        volatile boolean failLocks = false;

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
            if (failLocks) {
                return false;
            }
            return locks.add(lockKey);
        }

        @Override
        public void unlock(String lockKey) {
            locks.remove(lockKey);
        }
    }

    public static class DemoService {
        int calls = 0;

        @Idempotent
        public ApiResponse<Map<String, Object>> create(String name, int amount) {
            calls++;
            return ApiResponse.ok(Map.of("name", name, "amount", amount, "call", calls));
        }

        @Idempotent
        public ApiResponse<String> fail(String name) {
            calls++;
            throw BizException.conflict("business conflict");
        }
    }

    @BeforeEach
    void setUp() {
        store = new InMemoryStore();
        target = new DemoService();
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new IdempotencyAspect(store, new ObjectMapper()));
        proxy = factory.getProxy();
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        AuthContext.clear();
    }

    private MockHttpServletResponse bindRequest(String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/demo/items");
        if (key != null) {
            request.addHeader(IdempotencyAspect.HEADER, key);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));
        return response;
    }

    private static UserPrincipal user(String id) {
        return new UserPrincipal(id, "t-1", "d-1", "name", "e@example.com", Set.of("EMPLOYEE"), Set.of(), 0);
    }

    @Test
    void missingOrInvalidKeyRejectedBeforeInvocation() {
        bindRequest(null);
        assertThatThrownBy(() -> proxy.create("a", 1))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0401");

        bindRequest("short");
        assertThatThrownBy(() -> proxy.create("a", 1))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0402");
        assertThat(target.calls).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void replayReturnsCachedResponseAndMarkerHeader() {
        bindRequest(KEY);
        ApiResponse<Map<String, Object>> first = proxy.create("a", 1);
        assertThat(first.getErrorCode()).isEqualTo("00000");
        assertThat(first.getData()).containsEntry("call", 1);
        assertThat(store.locks).isEmpty();
        assertThat(store.cache).hasSize(1);

        MockHttpServletResponse replayResponse = bindRequest(KEY);
        ApiResponse<Map<String, Object>> second = proxy.create("a", 1);
        assertThat(second.getErrorCode()).isEqualTo("00000");
        assertThat(second.getData()).containsEntry("name", "a").containsEntry("call", 1);
        assertThat(second.getTraceId()).isEqualTo(first.getTraceId());
        assertThat(replayResponse.getHeader(IdempotencyAspect.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(target.calls).isEqualTo(1);
    }

    @Test
    void sameKeyDifferentPayloadReturnsA0429() {
        bindRequest(KEY);
        proxy.create("a", 1);
        bindRequest(KEY);
        assertThatThrownBy(() -> proxy.create("b", 1))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0429");
        assertThat(target.calls).isEqualTo(1);
    }

    @Test
    void differentKeysExecuteIndependently() {
        bindRequest("idem-key-aaaaaaaaaaaaaaaa");
        proxy.create("a", 1);
        bindRequest("idem-key-bbbbbbbbbbbbbbbb");
        proxy.create("a", 1);
        assertThat(target.calls).isEqualTo(2);
        assertThat(store.cache).hasSize(2);
    }

    @Test
    void keyIsScopedByUser() {
        bindRequest(KEY);
        AuthContext.set(user("u-1"));
        proxy.create("a", 1);

        bindRequest(KEY);
        AuthContext.set(user("u-2"));
        proxy.create("a", 1);
        assertThat(target.calls).isEqualTo(2);
        assertThat(store.cache).hasSize(2);
    }

    @Test
    void businessExceptionIsNotCachedAndLockReleased() {
        bindRequest(KEY);
        assertThatThrownBy(() -> proxy.fail("x"))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0430");
        assertThat(store.cache).isEmpty();
        assertThat(store.locks).isEmpty();

        bindRequest(KEY);
        assertThatThrownBy(() -> proxy.fail("x"))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0430");
        assertThat(target.calls).isEqualTo(2);
    }

    @Test
    void concurrentRequestWithSameKeyReturnsA0429() {
        store.failLocks = true;
        bindRequest(KEY);
        assertThatThrownBy(() -> proxy.create("a", 1))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0429");
        assertThat(target.calls).isZero();
    }

    @Test
    void nonWebInvocationBypassesIdempotency() {
        RequestContextHolder.resetRequestAttributes();
        ApiResponse<Map<String, Object>> first = proxy.create("a", 1);
        ApiResponse<Map<String, Object>> second = proxy.create("a", 1);
        assertThat(first.getData()).containsEntry("call", 1);
        assertThat(second.getData()).containsEntry("call", 2);
    }
}
