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

    /** 兼容旧调用：按 页码/页大小/总数/列表 构造（不做页码收敛，pages 按总数计算）。 */
    public static <T> PageResult<T> of(int pageNum, int pageSize, long total, List<T> list) {
        int safePageSize = pageSize < 1 ? PageQuery.DEFAULT_PAGE_SIZE : pageSize;
        int safePageNum = pageNum < 1 ? PageQuery.DEFAULT_PAGE_NUM : pageNum;
        int pages = (int) ((total + safePageSize - 1) / safePageSize);
        return new PageResult<>(safePageNum, safePageSize, total, pages, list);
    }

    public static <T> PageResult<T> empty(int pageNum, int pageSize) {
        int safePageSize = pageSize < 1 ? PageQuery.DEFAULT_PAGE_SIZE : pageSize;
        int safePageNum = pageNum < 1 ? PageQuery.DEFAULT_PAGE_NUM : pageNum;
        return new PageResult<>(safePageNum, safePageSize, 0, 0, Collections.emptyList());
    }
}
