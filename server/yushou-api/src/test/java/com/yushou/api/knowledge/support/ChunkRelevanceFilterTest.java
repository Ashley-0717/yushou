package com.yushou.api.knowledge.support;

import com.yushou.api.knowledge.dto.SearchChunk;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkRelevanceFilterTest {

    private static SearchChunk chunk(String chunkId, String docId, String score) {
        return new SearchChunk(chunkId, docId, "制度手册", 1, "", "内容-" + chunkId, score,
                "", "L1", "");
    }

    @Test
    void parseScoreTreatsInvalidValuesAsNaN() {
        assertThat(ChunkRelevanceFilter.parseScore(" 0.42 ")).isEqualTo(0.42d);
        assertThat(ChunkRelevanceFilter.parseScore("0.5")).isEqualTo(0.5d);
        assertThat(ChunkRelevanceFilter.parseScore(null)).isNaN();
        assertThat(ChunkRelevanceFilter.parseScore("")).isNaN();
        assertThat(ChunkRelevanceFilter.parseScore("not-number")).isNaN();
        assertThat(ChunkRelevanceFilter.parseScore("-0.1")).isNaN();
        assertThat(ChunkRelevanceFilter.parseScore("NaN")).isNaN();
        assertThat(ChunkRelevanceFilter.parseScore("Infinity")).isNaN();
    }

    @Test
    void filterByMinScoreDropsLowAndInvalidScores() {
        List<SearchChunk> result = ChunkRelevanceFilter.filterByMinScore(List.of(
                chunk("a", "d1", "0.9"),
                chunk("b", "d2", "0.30"),
                chunk("c", "d3", "0.29"),
                chunk("d", "d4", "bad"),
                chunk("e", "d5", null),
                chunk("f", "d6", "-1")));

        assertThat(result).extracting(SearchChunk::chunkId).containsExactly("a", "b");
    }

    @Test
    void filterAndRankAppliesRelativeThresholdAndSortsScoresDescending() {
        List<SearchChunk> result = ChunkRelevanceFilter.filterAndRank(List.of(
                chunk("low", "d-low", "0.62"),
                chunk("top", "d-top", "0.9"),
                chunk("boundary", "d-boundary", "0.63"),
                chunk("same", "d-same", "0.9"),
                chunk("noise", "d-noise", "0.1")), 8);

        // 最高分 0.9 的 70% = 0.63：0.62 与 0.1 被过滤；同分按 chunkId 升序
        assertThat(result).extracting(SearchChunk::chunkId)
                .containsExactly("same", "top", "boundary");
    }

    @Test
    void filterAndRankCapsPerDocumentAndMaxCitations() {
        List<SearchChunk> chunks = new ArrayList<>();
        chunks.add(chunk("a4", "d-a", "0.67"));
        chunks.add(chunk("a3", "d-a", "0.68"));
        chunks.add(chunk("a2", "d-a", "0.69"));
        chunks.add(chunk("a1", "d-a", "0.70"));
        chunks.add(chunk("b1", "d-b", "0.65"));
        chunks.add(chunk("c1", "d-c", "0.64"));

        List<SearchChunk> result = ChunkRelevanceFilter.filterAndRank(chunks, 8);
        // 同一文档 d-a 只保留分数最高的 3 条；其余文档不受影响
        assertThat(result).extracting(SearchChunk::chunkId)
                .containsExactly("a1", "a2", "a3", "b1", "c1");

        assertThat(ChunkRelevanceFilter.filterAndRank(chunks, 2))
                .extracting(SearchChunk::chunkId)
                .containsExactly("a1", "a2");
    }

    @Test
    void filterAndRankReturnsEmptyWhenNothingPassesAbsoluteThreshold() {
        List<SearchChunk> result = ChunkRelevanceFilter.filterAndRank(List.of(
                chunk("c1", "d1", "0.29"),
                chunk("c2", "d2", "bad")), 8);

        assertThat(result).isEmpty();
        assertThat(ChunkRelevanceFilter.filterAndRank(List.of(), 8)).isEmpty();
        assertThat(ChunkRelevanceFilter.filterAndRank(null, 8)).isEmpty();
    }

    @Test
    void filterAndRankWithQueryDropsUnrelatedChunksEvenWhenScoresAreHigh() {
        SearchChunk k1 = new SearchChunk("k1", "d1", "刻意练习.docx", 1, "", "一、什么是刻意练习？",
                "0.80", "", "L1", "");
        SearchChunk k2 = new SearchChunk("k2", "d1", "刻意练习.docx", 1, "", "刻意练习是一种有目的的练习",
                "0.72", "", "L1", "");
        SearchChunk k3 = new SearchChunk("k3", "d2", "费曼学习1", 1, "", "第四，精进需要刻意练习。",
                "0.70", "", "L1", "");
        SearchChunk b1 = new SearchChunk("b1", "d3", "MyISAM和InnoDB的区别.md", 1, "",
                "**B+树为什么IO的次数会更少：**", "0.66", "", "L1", "");
        SearchChunk b2 = new SearchChunk("b2", "d3", "MyISAM和InnoDB的区别.md", 1, "",
                "违反最左前缀：跳过某列，后面列全废", "0.64", "", "L1", "");
        SearchChunk a1 = new SearchChunk("a1", "d4", "Agent的记忆怎么设计.docx", 1, "",
                "16.Agent 的记忆怎么设计? 短期 Redis / Memory", "0.62", "", "L1", "");

        List<SearchChunk> result = ChunkRelevanceFilter.filterAndRank("什么是刻意练习",
                List.of(k1, k2, k3, b1, b2, a1), 5);

        assertThat(result).extracting(SearchChunk::chunkId).containsExactly("k1", "k2", "k3");
    }

    @Test
    void filterAndRankWithOnlyQuestionWordsFallsBackToScoreFiltering() {
        List<SearchChunk> result = ChunkRelevanceFilter.filterAndRank("为什么", List.of(
                chunk("high", "d1", "0.9"),
                chunk("low", "d2", "0.29")), 5);

        assertThat(result).extracting(SearchChunk::chunkId).containsExactly("high");
    }
}
