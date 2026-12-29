package com.yushou.api.knowledge.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.knowledge.config.EmbeddingProperties;
import com.yushou.api.knowledge.service.EmbeddingService;
import com.yushou.api.knowledge.service.impl.EmbeddingServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * B1 检索评测（手工触发，不进 CI 默认跑）：
 * 在 pgvector 库上对同一夹具语料分别用哈希基线与真实 text-embedding-v4 建向量，
 * 以 pgvector 余弦距离（&lt;=&gt;，与线上检索同一算子）取 Top-5，对比召回率。
 *
 * <p>运行前置（详见工作区《B1-评测运行手册.md》）：
 * <ul>
 *   <li>EVAL_DB_URL：jdbc:postgresql://host:port/db（pgvector 库，独立评测库，勿指向生产）</li>
 *   <li>EVAL_DB_USER / EVAL_DB_PASSWORD：默认 eval / eval</li>
 *   <li>QWEN_API_KEY：真实模型必需；缺失时响亮失败，绝不静默用哈希冒充真实模型</li>
 * </ul>
 * 验收：真实模型 Top-5 召回率较哈希基线 ≥ +15 个百分点（spec 六节 B1 行）。
 * 报告写入 target/kb-retrieval-eval-report.txt（含分数分位数，供阈值重调取证）。</p>
 */
@EnabledIfEnvironmentVariable(named = "EVAL_DB_URL", matches = ".+")
class KbRetrievalEvalRunner {

    private static final String REAL_MODEL = "text-embedding-v4";
    private static final int TOP_K = 5;
    private static final double REQUIRED_GAIN = 0.15d;

    @Test
    void top5RecallRealVsHash() throws Exception {
        String apiKey = System.getenv("QWEN_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            fail("QWEN_API_KEY is required for real-model evaluation (no silent hash fallback)");
        }
        ObjectMapper json = new ObjectMapper();
        JsonNode fixture;
        try (InputStream in = getClass().getResourceAsStream("/kb-retrieval-eval.json")) {
            assertThat(in).as("fixture kb-retrieval-eval.json on classpath").isNotNull();
            fixture = json.readTree(in);
        }
        List<Long> docIds = new ArrayList<>();
        List<String> docNames = new ArrayList<>();
        List<String> chunkTexts = new ArrayList<>();
        List<Long> chunkDocIds = new ArrayList<>();
        for (JsonNode doc : fixture.path("documents")) {
            long docId = doc.path("id").asLong();
            docIds.add(docId);
            docNames.add(doc.path("name").asText());
            for (JsonNode chunk : doc.path("chunks")) {
                chunkTexts.add(chunk.asText());
                chunkDocIds.add(docId);
            }
        }
        List<String> queries = new ArrayList<>();
        List<Set<Long>> relevants = new ArrayList<>();
        for (JsonNode q : fixture.path("queries")) {
            queries.add(q.path("query").asText());
            Set<Long> rel = new LinkedHashSet<>();
            for (JsonNode id : q.path("relevantDocumentIds")) {
                rel.add(id.asLong());
            }
            relevants.add(rel);
        }
        assertThat(queries.size()).as("至少 30 条查询").isGreaterThanOrEqualTo(30);
        assertThat(docIds.size()).as("至少 10 篇文档").isGreaterThanOrEqualTo(10);

        QwenProperties qwen = new QwenProperties();
        qwen.setApiKey(apiKey);
        EmbeddingService embedding = new EmbeddingServiceImpl(qwen, new EmbeddingProperties(), json);

        String url = System.getenv("EVAL_DB_URL");
        String user = envOr("EVAL_DB_USER", "eval");
        String password = envOr("EVAL_DB_PASSWORD", "eval");
        StringBuilder report = new StringBuilder();
        report.append("B1 检索评测报告\n");
        report.append("语料：").append(docIds.size()).append(" 篇文档 / ")
                .append(chunkTexts.size()).append(" 个切片；查询：").append(queries.size()).append(" 条；Top-")
                .append(TOP_K).append("\n\n");

        double hashRecall;
        double realRecall;
        try (Connection conn = DriverManager.getConnection(url, user, password)) {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("CREATE EXTENSION IF NOT EXISTS vector");
                stmt.execute("DROP TABLE IF EXISTS kb_eval_chunk");
                stmt.execute("CREATE TABLE kb_eval_chunk ("
                        + "model VARCHAR(64) NOT NULL, doc_id BIGINT NOT NULL, content TEXT NOT NULL, "
                        + "embedding vector(1024) NOT NULL)");
            }
            hashRecall = evaluate(conn, embedding, EmbeddingService.LOCAL_HASH_MODEL,
                    chunkTexts, chunkDocIds, queries, relevants, report);
            realRecall = evaluate(conn, embedding, REAL_MODEL,
                    chunkTexts, chunkDocIds, queries, relevants, report);
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("DROP TABLE IF EXISTS kb_eval_chunk");
            }
        }
        double gain = realRecall - hashRecall;
        report.append(String.format("%n哈希基线 Top-5 召回率：%.4f%n", hashRecall));
        report.append(String.format("真实模型 Top-5 召回率：%.4f%n", realRecall));
        report.append(String.format("差值：%.4f（验收要求 ≥ %.2f）→ %s%n",
                gain, REQUIRED_GAIN, gain >= REQUIRED_GAIN ? "达标" : "未达标"));

        Path out = Path.of("target", "kb-retrieval-eval-report.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report.toString(), StandardCharsets.UTF_8);
        System.out.println(report);
        System.out.println("报告已写入: " + out.toAbsolutePath());

        assertThat(gain)
                .as("Top-5 召回率差值须 ≥ +15pp，详见 " + out.toAbsolutePath())
                .isGreaterThanOrEqualTo(REQUIRED_GAIN);
    }

    private double evaluate(Connection conn, EmbeddingService embedding, String model,
                            List<String> chunkTexts, List<Long> chunkDocIds,
                            List<String> queries, List<Set<Long>> relevants,
                            StringBuilder report) throws Exception {
        List<float[]> vectors = embedding.embedBatch(chunkTexts, model);
        try (PreparedStatement insert = conn.prepareStatement(
                "INSERT INTO kb_eval_chunk(model, doc_id, content, embedding) VALUES (?, ?, ?, ?::vector)")) {
            for (int i = 0; i < chunkTexts.size(); i++) {
                insert.setString(1, model);
                insert.setLong(2, chunkDocIds.get(i));
                insert.setString(3, chunkTexts.get(i));
                insert.setString(4, embedding.toLiteral(vectors.get(i)));
                insert.addBatch();
            }
            insert.executeBatch();
        }
        report.append("=== 模型：").append(model).append(" ===\n");
        List<Double> relevantSims = new ArrayList<>();
        List<Double> nonRelevantSims = new ArrayList<>();
        double recallSum = 0d;
        for (int q = 0; q < queries.size(); q++) {
            String query = queries.get(q);
            Set<Long> relevant = relevants.get(q);
            String queryLiteral = embedding.toLiteral(embedding.embed(query, model));
            Set<Long> retrieved = new LinkedHashSet<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT doc_id, 1 - (embedding <=> ?::vector) AS sim FROM kb_eval_chunk "
                            + "WHERE model = ? ORDER BY embedding <=> ?::vector LIMIT " + TOP_K)) {
                ps.setString(1, queryLiteral);
                ps.setString(2, model);
                ps.setString(3, queryLiteral);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long docId = rs.getLong("doc_id");
                        double sim = rs.getDouble("sim");
                        retrieved.add(docId);
                        if (relevant.contains(docId)) {
                            relevantSims.add(sim);
                        } else {
                            nonRelevantSims.add(sim);
                        }
                    }
                }
            }
            Set<Long> hit = new LinkedHashSet<>(retrieved);
            hit.retainAll(relevant);
            double recall = relevant.isEmpty() ? 0d : (double) hit.size() / relevant.size();
            recallSum += recall;
            report.append(String.format("q%02d recall=%.2f  %s%n", q + 1, recall, query));
        }
        double avgRecall = recallSum / queries.size();
        report.append(String.format("平均 Top-5 召回率：%.4f%n", avgRecall));
        report.append("相关命中相似度分位数 ").append(quantiles(relevantSims)).append('\n');
        report.append("非相关 Top-5 相似度分位数 ").append(quantiles(nonRelevantSims)).append("\n\n");
        return avgRecall;
    }

    private static String quantiles(List<Double> values) {
        if (values.isEmpty()) {
            return "[无样本]";
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return String.format("n=%d p10=%.3f p25=%.3f p50=%.3f p75=%.3f p90=%.3f",
                sorted.size(), percentile(sorted, 10), percentile(sorted, 25), percentile(sorted, 50),
                percentile(sorted, 75), percentile(sorted, 90));
    }

    private static double percentile(List<Double> sorted, int p) {
        int idx = (int) Math.ceil(p / 100d * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(idx, sorted.size() - 1)));
    }

    private static String envOr(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}