package com.yushou.api.auth;

import com.yushou.api.auth.dto.FeishuIdentity;
import com.yushou.api.auth.support.ProvisionRequestStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 5.1 扫码认领 Redis 暂存（接口设计文档 V1.2 · 15.2.2）。 */
@ExtendWith(MockitoExtension.class)
class ProvisionRequestStoreTest {

    private static final long TENANT_ID = 1938471029384760000L;
    private static final String KEY = "feishu:provision:requests:" + TENANT_ID;
    private static final String OPEN_ID = "ou_6ddeb46789abcdef";

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private HashOperations<String, String, String> hash;
    @InjectMocks private ProvisionRequestStore store;

    @SuppressWarnings("unchecked")
    private void stubHash() {
        org.mockito.Mockito.doReturn(hash).when(redisTemplate).opsForHash();
    }

    private static FeishuIdentity identity() {
        return new FeishuIdentity(OPEN_ID, "on_abc", "李艳雪", "", "li@example.com", "199a29a06fd61bb3");
    }

    @Test
    void submitIncrementsRequestCountAndRefreshesHashTtl() {
        stubHash();
        when(hash.get(KEY, OPEN_ID)).thenReturn(null,
                "{\"tenantId\":" + TENANT_ID + ",\"tenantKey\":\"199a29a06fd61bb3\",\"openId\":\"" + OPEN_ID
                        + "\",\"unionId\":\"on_abc\",\"name\":\"李艳雪\",\"email\":\"li@example.com\","
                        + "\"requestedAt\":1000,\"requestCount\":1}");

        store.submit(TENANT_ID, "199a29a06fd61bb3", identity());
        store.submit(TENANT_ID, "199a29a06fd61bb3", identity());

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(hash, org.mockito.Mockito.times(2)).put(eq(KEY), eq(OPEN_ID), json.capture());
        assertThat(json.getAllValues().get(0)).contains("\"requestCount\":1");
        assertThat(json.getAllValues().get(1)).contains("\"requestCount\":2");
        verify(redisTemplate, org.mockito.Mockito.times(2)).expire(KEY, Duration.ofDays(7));
    }

    @Test
    void listFiltersExpiredRequestsAndSortsDesc() {
        stubHash();
        long now = System.currentTimeMillis();
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(OPEN_ID, "{\"tenantId\":" + TENANT_ID + ",\"tenantKey\":\"199a29a06fd61bb3\",\"openId\":\""
                + OPEN_ID + "\",\"unionId\":\"\",\"name\":\"李艳雪\",\"email\":\"\","
                + "\"requestedAt\":" + (now - 1000) + ",\"requestCount\":2}");
        String staleOpenId = "ou_stale0000000000";
        entries.put(staleOpenId, "{\"tenantId\":" + TENANT_ID + ",\"tenantKey\":\"199a29a06fd61bb3\",\"openId\":\""
                + staleOpenId + "\",\"unionId\":\"\",\"name\":\"过期\",\"email\":\"\","
                + "\"requestedAt\":" + (now - Duration.ofHours(25).toMillis()) + ",\"requestCount\":1}");
        when(hash.entries(KEY)).thenReturn(entries);

        List<ProvisionRequestStore.ProvisionRequest> list = store.list(TENANT_ID);

        assertThat(list).hasSize(1);
        assertThat(list.get(0).openId()).isEqualTo(OPEN_ID);
        assertThat(list.get(0).requestCount()).isEqualTo(2);
        verify(hash).delete(KEY, staleOpenId);
    }

    @Test
    void findResolvesBySha256RequestIdAndRejectsInvalid() {
        stubHash();
        long now = System.currentTimeMillis();
        String json = "{\"tenantId\":" + TENANT_ID + ",\"tenantKey\":\"199a29a06fd61bb3\",\"openId\":\""
                + OPEN_ID + "\",\"unionId\":\"\",\"name\":\"李艳雪\",\"email\":\"\","
                + "\"requestedAt\":" + now + ",\"requestCount\":1}";
        when(hash.entries(KEY)).thenReturn(Map.of(OPEN_ID, json));

        assertThat(store.find(TENANT_ID, ProvisionRequestStore.requestIdOf(OPEN_ID)))
                .isPresent().get().extracting(ProvisionRequestStore.ProvisionRequest::name).isEqualTo("李艳雪");
        assertThat(store.find(TENANT_ID, "not-a-sha256")).isEmpty();
        assertThat(store.find(TENANT_ID, ProvisionRequestStore.requestIdOf("ou_other"))).isEmpty();
    }

    @Test
    void removeDeletesHashField() {
        stubHash();
        store.remove(TENANT_ID, OPEN_ID);
        verify(hash).delete(KEY, OPEN_ID);
    }

    @Test
    void masksOpenId() {
        assertThat(ProvisionRequestStore.maskOpenId(OPEN_ID)).isEqualTo("ou_6dd****cdef");
        assertThat(ProvisionRequestStore.maskOpenId("ou_short")).isEqualTo("****");
        assertThat(ProvisionRequestStore.maskOpenId("")).isEmpty();
    }
}
