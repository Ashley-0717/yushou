package com.yushou.common.api;

import lombok.Getter;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 统一分页响应体（接口设计文档 2.6 / 3.1）：{pageNum, pageSize, total, pages, list}。
 */
@Getter
public final class PageResult<T> implements Serializable {

    private final int pageNum;
    private final int pageSize;
    private final long total;
    private final int pages;
    private final List<T> list;

    public PageResult(int pageNum, int pageSize, long total, int pages, List<T> list) {
        this.pageNum = pageNum;
        this.pageSize = pageSize;
        this.total = total;
        this.pages = pages;
        this.list = list == null ? Collections.emptyList() : list;
    }

    /**
     * 以查询条件与总数构造分页结果。调用方应先使用 {@link PageQuery#clampPageNum(long)} 查询数据。
     */
    public static <T> PageResult<T> of(List<T> list, long total, PageQuery query) {
        PageQuery q = query == null ? new PageQuery() : query;
        return of(list, total, q.resolvedPageNum(), q.resolvedPageSize());
    }

    public static <T> PageResult<T> of(List<T> list, long total, int pageNum, int pageSize) {
        int safePageSize = pageSize < 1 ? PageQuery.DEFAULT_PAGE_SIZE : pageSize;
        int safePageNum = pageNum < 1 ? PageQuery.DEFAULT_PAGE_NUM : pageNum;
        if (total <= 0) {
            return new PageResult<>(safePageNum, safePageSize, 0, 0, Collections.emptyList());
        }
        int pages = (int) ((total + safePageSize - 1) / safePageSize);
        int effectivePageNum = Math.min(safePageNum, pages);
        return new PageResult<>(effectivePageNum, safePageSize, total, pages, list);
    }

    public static <T> PageResult<T> empty(PageQuery query) {
        PageQuery q = query == null ? new PageQuery() : query;
        return new PageResult<>(q.resolvedPageNum(), q.resolvedPageSize(), 0, 0, Collections.emptyList());
    }
}
