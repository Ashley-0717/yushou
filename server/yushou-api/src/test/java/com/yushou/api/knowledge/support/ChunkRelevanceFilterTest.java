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
                chunk("b", "d2", "0.28"),
                chunk("c", "d3", "0.27"),
                chunk("d", "d4", "bad"),
                chunk("e", "d5", null),
                chunk("f", "d6", "-1")));

        assertThat(result).extracting(SearchChunk::chunkId).containsExactly("a", "b");
    }

    @Test
    void filterAndRankAppliesRelativeThresholdAndSortsScoresDescending() {
        List<SearchChunk> result = ChunkRelevanceFilter.filterAndRank(List.of(
                chunk("low", "d-low", "0.49"),
                chunk("top", "d-top", "0.9"),
                chunk("boundary", "d-boundary", "0.50"),
                chunk("same", "d-same", "0.9"),
                chunk("noise", "d-noise", "0.1")), 8);

        // 最高分 0.9 的 55% = 0.495：0.49 与 0.1 被过滤；同分按 chunkId 升序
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
                chunk("c1", "d1", "0.27"),
                chunk("c2", "d2", "bad")), 8);

        assertThat(result).isEmpty();
        assertThat(ChunkRelevanceFilter.filterAndRank(List.of(), 8)).isEmpty();
        assertThat(ChunkRelevanceFilter.filterAndRank(null, 8)).isEmpty();
    }
}
