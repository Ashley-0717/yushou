package com.yushou.common.api;

import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PageQueryTest {

    @Test
    void defaultsAndNormalization() {
        PageQuery query = new PageQuery();
        assertThat(query.resolvedPageNum()).isEqualTo(1);
        assertThat(query.resolvedPageSize()).isEqualTo(20);
        assertThat(query.isAsc()).isFalse();

        query.setPageNum(0);
        assertThat(query.resolvedPageNum()).isEqualTo(1);
        query.setPageNum(null);
        assertThat(query.resolvedPageNum()).isEqualTo(1);
        query.setPageSize(null);
        assertThat(query.resolvedPageSize()).isEqualTo(20);
    }

    @Test
    void pageSizeOutOfRangeThrowsA0403() {
        PageQuery query = PageQuery.of(1, 0);
        assertThatThrownBy(query::resolvedPageSize)
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0403");

        PageQuery tooLarge = PageQuery.of(1, 101);
        assertThatThrownBy(tooLarge::validate)
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0403");
    }

    @Test
    void sortOrderAndWhitelist() {
        PageQuery query = PageQuery.of(2, 10);
        query.setSortOrder("asc");
        assertThat(query.isAsc()).isTrue();
        query.setSortOrder("DESC");
        assertThat(query.isAsc()).isFalse();
        query.setSortOrder("sideways");
        assertThatThrownBy(query::validate)
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0402");

        Set<String> allowed = PageQuery.allow("createdAt", "title");
        query.setSortBy("createdAt");
        assertThat(query.requireAllowedSortBy(allowed)).isEqualTo("createdAt");
        query.setSortBy("title; DROP TABLE x");
        assertThatThrownBy(() -> query.requireAllowedSortBy(allowed))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0402");
        query.setSortBy(null);
        assertThat(query.requireAllowedSortBy(allowed)).isNull();
    }

    @Test
    void clampPageNumReturnsLastPage() {
        PageQuery query = PageQuery.of(99, 20);
        assertThat(query.clampPageNum(137)).isEqualTo(7);
        assertThat(query.clampPageNum(0)).isEqualTo(99);
        assertThat(PageQuery.of(1, 20).clampPageNum(20)).isEqualTo(1);
    }

    @Test
    void pageResultCalculatesPagesAndHandlesEmpty() {
        PageQuery query = PageQuery.of(2, 20);
        PageResult<String> result = PageResult.of(List.of("a", "b"), 137, query);
        assertThat(result.getPageNum()).isEqualTo(2);
        assertThat(result.getPageSize()).isEqualTo(20);
        assertThat(result.getTotal()).isEqualTo(137);
        assertThat(result.getPages()).isEqualTo(7);
        assertThat(result.getList()).containsExactly("a", "b");

        PageResult<String> empty = PageResult.of(null, 0, PageQuery.of(3, 10));
        assertThat(empty.getPageNum()).isEqualTo(3);
        assertThat(empty.getPages()).isZero();
        assertThat(empty.getTotal()).isZero();
        assertThat(empty.getList()).isEmpty();

        PageResult<String> outOfRange = PageResult.of(List.of("last"), 45, PageQuery.of(9, 20));
        assertThat(outOfRange.getPages()).isEqualTo(3);
        assertThat(outOfRange.getPageNum()).isEqualTo(3);
        assertThat(PageResult.empty(PageQuery.of(2, 50)).getPageSize()).isEqualTo(50);
    }
}
