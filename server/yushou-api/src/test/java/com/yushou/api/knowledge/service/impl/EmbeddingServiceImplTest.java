package com.yushou.api.knowledge.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.knowledge.config.EmbeddingProperties;
import com.yushou.api.knowledge.service.EmbeddingService;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** B1 Task 1：模型路由接口——无密钥哈希模式与现状一致，非法模型拒绝，批量默认循环。 */
class EmbeddingServiceImplTest {

    private EmbeddingServiceImpl service(String apiKey) {
        QwenProperties qwen = new QwenProperties();
        qwen.setApiKey(apiKey);
        return new EmbeddingServiceImpl(qwen, new EmbeddingProperties(), new ObjectMapper());
    }

    @Test
    void hashModeWhenNoApiKey() {
        EmbeddingServiceImpl svc = service("");
        assertThat(svc.activeModelId()).isEqualTo(EmbeddingService.LOCAL_HASH_MODEL);

        float[] v1 = svc.embed("会议室预约流程", EmbeddingService.LOCAL_HASH_MODEL);
        float[] v2 = svc.embed("会议室预约流程", EmbeddingService.LOCAL_HASH_MODEL);
        assertThat(v1).hasSize(1024);
        double norm = 0d;
        for (float v : v1) {
            norm += (double) v * v;
        }
        assertThat(Math.sqrt(norm)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-5));
        assertThat(v1).containsExactly(v2);
    }

    @Test
    void activeModelFollowsConfig() {
        assertThat(service("sk-test").activeModelId()).isEqualTo("text-embedding-v4");
    }

    @Test
    void unknownModelRejected() {
        assertThatThrownBy(() -> service("").embed("x", "bogus-model"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("A0402");
    }

    @Test
    void batchDefaultLoops() {
        EmbeddingServiceImpl svc = service("");
        List<float[]> batch = svc.embedBatch(List.of("a", "b"), EmbeddingService.LOCAL_HASH_MODEL);
        assertThat(batch).hasSize(2);
        assertThat(batch.get(0)).containsExactly(svc.embed("a", EmbeddingService.LOCAL_HASH_MODEL));
        assertThat(batch.get(1)).containsExactly(svc.embed("b", EmbeddingService.LOCAL_HASH_MODEL));
        assertThat(batch.get(0)).hasSize(1024);
    }

    @Test
    void toLiteralFormat() {
        EmbeddingServiceImpl svc = service("");
        String literal = svc.toLiteral(svc.embed("会议室", EmbeddingService.LOCAL_HASH_MODEL));
        assertThat(literal).startsWith("[").endsWith("]").contains(",");
        assertThat(literal.substring(1, literal.indexOf(','))).matches("-?\\d+\\.\\d{6}");
    }

    // ===================== Task 2: DashScope 真实嵌入客户端 =====================
    // （Task 1 的 realModelNotWiredYetThrows 桩测试已随真实客户端接入移除）

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private java.net.http.HttpClient httpClient;

    private EmbeddingServiceImpl realService() {
        QwenProperties qwen = new QwenProperties();
        qwen.setApiKey("sk-test");
        EmbeddingProperties props = new EmbeddingProperties();
        props.setRetryBackoffMillis(1); // 测试加速退避
        httpClient = org.mockito.Mockito.mock(java.net.http.HttpClient.class);
        return new EmbeddingServiceImpl(qwen, props, JSON, httpClient);
    }

    @SuppressWarnings("unchecked")
    private void stubResponse(int status, String body) throws Exception {
        java.net.http.HttpResponse<String> resp = org.mockito.Mockito.mock(java.net.http.HttpResponse.class);
        org.mockito.Mockito.when(resp.statusCode()).thenReturn(status);
        org.mockito.Mockito.when(resp.body()).thenReturn(body);
        org.mockito.Mockito.when(httpClient.send(org.mockito.ArgumentMatchers.any(java.net.http.HttpRequest.class),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<String>>any()))
                .thenReturn(resp);
    }

    /** 构造 /embeddings 响应：data[i] = {index, embedding}，向量首元素为 marker 便于断言顺序。 */
    private static String embeddingsResponse(int... indexMarkerPairs) {
        StringBuilder sb = new StringBuilder("{\"data\":[");
        for (int i = 0; i < indexMarkerPairs.length; i += 2) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"index\":").append(indexMarkerPairs[i]).append(",\"embedding\":[")
                    .append(indexMarkerPairs[i + 1]);
            for (int d = 1; d < 1024; d++) {
                sb.append(",0");
            }
            sb.append("]}");
        }
        return sb.append("]}").toString();
    }

    private static String requestBody(java.net.http.HttpRequest request) {
        StringBuilder sb = new StringBuilder();
        request.bodyPublisher().ifPresent(p -> p.subscribe(new java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer>() {
            @Override public void onSubscribe(java.util.concurrent.Flow.Subscription s) { s.request(Long.MAX_VALUE); }
            @Override public void onNext(java.nio.ByteBuffer item) {
                byte[] bytes = new byte[item.remaining()];
                item.get(bytes);
                sb.append(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            }
            @Override public void onError(Throwable t) { }
            @Override public void onComplete() { }
        }));
        return sb.toString();
    }

    @Test
    void requestBodyPinsModelAndDim() throws Exception {
        EmbeddingServiceImpl svc = realService();
        stubResponse(200, embeddingsResponse(0, 1, 1, 2));
        svc.embedBatch(List.of("a", "b"), "text-embedding-v4");

        org.mockito.ArgumentCaptor<java.net.http.HttpRequest> captor =
                org.mockito.ArgumentCaptor.forClass(java.net.http.HttpRequest.class);
        org.mockito.Mockito.verify(httpClient).send(captor.capture(),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<String>>any());
        java.net.http.HttpRequest req = captor.getValue();
        assertThat(req.uri().toString()).endsWith("/embeddings");
        assertThat(req.headers().firstValue("Authorization")).contains("Bearer sk-test");
        com.fasterxml.jackson.databind.JsonNode body = JSON.readTree(requestBody(req));
        assertThat(body.path("model").asText()).isEqualTo("text-embedding-v4");
        assertThat(body.path("dimensions").asInt()).isEqualTo(1024);
        assertThat(body.path("input").get(0).asText()).isEqualTo("a");
        assertThat(body.path("input").get(1).asText()).isEqualTo("b");
    }

    @Test
    void responseReorderedByIndex() throws Exception {
        EmbeddingServiceImpl svc = realService();
        stubResponse(200, embeddingsResponse(1, 20, 0, 10)); // index=1 在前
        List<float[]> vectors = svc.embedBatch(List.of("a", "b"), "text-embedding-v4");
        assertThat(vectors.get(0)[0]).isEqualTo(10f); // 入参第 0 条拿到 index=0 的向量
        assertThat(vectors.get(1)[0]).isEqualTo(20f);
    }

    @Test
    void batchSplitAtTen() throws Exception {
        EmbeddingServiceImpl svc = realService();
        org.mockito.Mockito.when(httpClient.send(org.mockito.ArgumentMatchers.any(java.net.http.HttpRequest.class),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    java.net.http.HttpRequest req = inv.getArgument(0);
                    com.fasterxml.jackson.databind.JsonNode input = JSON.readTree(requestBody(req)).path("input");
                    StringBuilder sb = new StringBuilder("{\"data\":[");
                    for (int i = 0; i < input.size(); i++) {
                        if (i > 0) {
                            sb.append(',');
                        }
                        int marker = Integer.parseInt(input.get(i).asText().substring(1));
                        sb.append("{\"index\":").append(i).append(",\"embedding\":[").append(marker);
                        for (int d = 1; d < 1024; d++) {
                            sb.append(",0");
                        }
                        sb.append("]}");
                    }
                    @SuppressWarnings("unchecked")
                    java.net.http.HttpResponse<String> resp = org.mockito.Mockito.mock(java.net.http.HttpResponse.class);
                    org.mockito.Mockito.when(resp.statusCode()).thenReturn(200);
                    org.mockito.Mockito.when(resp.body()).thenReturn(sb.append("]}").toString());
                    return resp;
                });
        List<String> texts = new java.util.ArrayList<>();
        for (int i = 0; i < 25; i++) {
            texts.add("t" + i);
        }
        List<float[]> vectors = svc.embedBatch(texts, "text-embedding-v4");
        assertThat(vectors).hasSize(25);
        for (int i = 0; i < 25; i++) {
            assertThat(vectors.get(i)[0]).isEqualTo((float) i);
        }
        org.mockito.Mockito.verify(httpClient, org.mockito.Mockito.times(3)).send(
                org.mockito.ArgumentMatchers.any(java.net.http.HttpRequest.class),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<String>>any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void retryOn429ThenSuccess() throws Exception {
        EmbeddingServiceImpl svc = realService();
        java.net.http.HttpResponse<String> tooMany = org.mockito.Mockito.mock(java.net.http.HttpResponse.class);
        org.mockito.Mockito.when(tooMany.statusCode()).thenReturn(429);
        org.mockito.Mockito.when(tooMany.body()).thenReturn("{\"error\":{\"message\":\"rate limited\"}}");
        java.net.http.HttpResponse<String> ok = org.mockito.Mockito.mock(java.net.http.HttpResponse.class);
        org.mockito.Mockito.when(ok.statusCode()).thenReturn(200);
        org.mockito.Mockito.when(ok.body()).thenReturn(embeddingsResponse(0, 7));
        org.mockito.Mockito.when(httpClient.send(org.mockito.ArgumentMatchers.any(java.net.http.HttpRequest.class),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<String>>any()))
                .thenReturn(tooMany, ok);
        List<float[]> vectors = svc.embedBatch(List.of("a"), "text-embedding-v4");
        assertThat(vectors.get(0)[0]).isEqualTo(7f);
        org.mockito.Mockito.verify(httpClient, org.mockito.Mockito.times(2)).send(
                org.mockito.ArgumentMatchers.any(java.net.http.HttpRequest.class),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<String>>any());
    }

    @Test
    void failAfterRetriesThrowsNoHashFallback() throws Exception {
        EmbeddingServiceImpl svc = realService();
        stubResponse(500, "{\"error\":{\"message\":\"boom\"}}");
        assertThatThrownBy(() -> svc.embedBatch(List.of("a"), "text-embedding-v4"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("C0101");
        org.mockito.Mockito.verify(httpClient, org.mockito.Mockito.times(3)).send(
                org.mockito.ArgumentMatchers.any(java.net.http.HttpRequest.class),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<String>>any());
    }

    @Test
    void dimensionMismatchRejected() throws Exception {
        EmbeddingServiceImpl svc = realService();
        StringBuilder sb = new StringBuilder("{\"data\":[{\"index\":0,\"embedding\":[1");
        for (int d = 1; d < 768; d++) {
            sb.append(",0");
        }
        stubResponse(200, sb.append("]}]}").toString());
        assertThatThrownBy(() -> svc.embedBatch(List.of("a"), "text-embedding-v4"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("C0102");
    }

    @Test
    void missingIndexRejected() throws Exception {
        EmbeddingServiceImpl svc = realService();
        stubResponse(200, embeddingsResponse(0, 1)); // 2 条入参只回 index=0
        assertThatThrownBy(() -> svc.embedBatch(List.of("a", "b"), "text-embedding-v4"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("C0102");
    }

    @Test
    void apiKeyNeverInExceptionOrLog() throws Exception {
        EmbeddingServiceImpl svc = realService();
        stubResponse(500, "{\"error\":{\"message\":\"invalid key sk-test provided\"}}");
        assertThatThrownBy(() -> svc.embedBatch(List.of("a"), "text-embedding-v4"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("sk-test"));
    }

    @Test
    void emptyBatchNoHttp() throws Exception {
        EmbeddingServiceImpl svc = realService();
        assertThat(svc.embedBatch(List.of(), "text-embedding-v4")).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(httpClient);
    }

    @Test
    void hashBatchNeverTouchesHttp() throws Exception {
        EmbeddingServiceImpl svc = realService(); // 有密钥，但显式哈希模型仍走本地
        List<float[]> vectors = svc.embedBatch(List.of("a", "b"), EmbeddingService.LOCAL_HASH_MODEL);
        assertThat(vectors).hasSize(2);
        assertThat(vectors.get(0)).containsExactly(svc.embed("a", EmbeddingService.LOCAL_HASH_MODEL));
        org.mockito.Mockito.verifyNoInteractions(httpClient);
    }

    @Test
    @SuppressWarnings("unchecked")
    void retryOnTimeoutThenSuccess() throws Exception {
        EmbeddingServiceImpl svc = realService();
        java.net.http.HttpResponse<String> ok = org.mockito.Mockito.mock(java.net.http.HttpResponse.class);
        org.mockito.Mockito.when(ok.statusCode()).thenReturn(200);
        org.mockito.Mockito.when(ok.body()).thenReturn(embeddingsResponse(0, 9));
        org.mockito.Mockito.when(httpClient.send(org.mockito.ArgumentMatchers.any(java.net.http.HttpRequest.class),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<String>>any()))
                .thenThrow(new java.net.http.HttpTimeoutException("timeout"))
                .thenReturn(ok);
        assertThat(svc.embedBatch(List.of("a"), "text-embedding-v4").get(0)[0]).isEqualTo(9f);
    }
}