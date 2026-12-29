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

    @Test
    void realModelNotWiredYetThrows() {
        assertThatThrownBy(() -> service("sk-test").embed("x", "text-embedding-v4"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo("C0101");
    }
}