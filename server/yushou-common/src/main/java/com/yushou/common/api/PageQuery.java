package com.yushou.common.api;

import com.yushou.common.exception.BizException;
import lombok.Data;

import java.util.Collections;
import java.util.Set;

/**
 * 列表接口统一分页查询参数（接口设计文档 2.6）。
 *
 * <pre>
 * pageNum  默认 1；小于 1 按 1 处理
 * pageSize 默认 20；允许 1~100，越界抛 A0403
 * sortBy   默认空；只允许接口白名单字段，非法抛 A0402
 * sortOrder ASC/DESC，默认 DESC
 * </pre>
 *
 * 典型用法：
 * <pre>
 * long total = mapper.countByCondition(...);
 * int pageNum = query.clampPageNum(total);
 * List&lt;XxxVO&gt; list = mapper.selectPage(pageNum, query.resolvedPageSize(), query.requireAllowedSortBy(ALLOWED_SORT_FIELDS), query.isAsc());
 * return PageResult.of(list, total, query);
 * </pre>
 */
@Data
public class PageQuery {

    public static final int DEFAULT_PAGE_NUM = 1;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;
    public static final String DEFAULT_SORT_ORDER = "DESC";

    private Integer pageNum = DEFAULT_PAGE_NUM;
    private Integer pageSize = DEFAULT_PAGE_SIZE;
    private String sortBy;
    private String sortOrder = DEFAULT_SORT_ORDER;

    public static PageQuery of(Integer pageNum, Integer pageSize) {
        PageQuery q = new PageQuery();
        q.setPageNum(pageNum);
        q.setPageSize(pageSize);
        return q;
    }

    /** 生效页码：小于 1 时按第 1 页处理。 */
    public int resolvedPageNum() {
        return pageNum == null || pageNum < 1 ? DEFAULT_PAGE_NUM : pageNum;
    }

    /** 生效每页条数：未传取默认 20；显式越界抛 A0403。 */
    public int resolvedPageSize() {
        if (pageSize == null) {
            return DEFAULT_PAGE_SIZE;
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "pageSize must be between 1 and " + MAX_PAGE_SIZE + ", got " + pageSize);
        }
        return pageSize;
    }

    /** 校验分页与排序方向参数；Controller 入口可显式调用，也可由 resolvedPageSize()/isAsc() 触发。 */
    public void validate() {
        resolvedPageSize();
        isAsc();
    }

    /**
     * 校验 sortBy 是否在接口白名单内并返回之；未传返回 null。
     * 非法字段抛 A0402。
     */
    public String requireAllowedSortBy(Set<String> allowedFields) {
        if (sortBy == null || sortBy.isBlank()) {
            return null;
        }
        String field = sortBy.trim();
        if (allowedFields == null || !allowedFields.contains(field)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "unsupported sortBy: " + field);
        }
        return field;
    }

    /** 是否升序；sortOrder 仅允许 ASC/DESC（忽略大小写），其余抛 A0402。 */
    public boolean isAsc() {
        if (sortOrder == null || sortOrder.isBlank()) {
            return false;
        }
        String order = sortOrder.trim();
        if ("ASC".equalsIgnoreCase(order)) {
            return true;
        }
        if ("DESC".equalsIgnoreCase(order)) {
            return false;
        }
        throw BizException.of(ErrorCode.PARAM_INVALID, "unsupported sortOrder: " + order + " (expected ASC or DESC)");
    }

    /**
     * 根据总数把页码收敛到最后一页（接口文档 2.6：请求页大于总页数时返回最后一页；总数为 0 时保持原页码）。
     */
    public int clampPageNum(long total) {
        int size = resolvedPageSize();
        int requested = resolvedPageNum();
        if (total <= 0) {
            return requested;
        }
        long pages = (total + size - 1) / size;
        return (int) Math.min(requested, pages);
    }

    /** 允许排序字段的便捷构造（空集合表示不允许任何字段）。 */
    public static Set<String> allow(String... fields) {
        return fields == null || fields.length == 0 ? Collections.emptySet() : Set.of(fields);
    }
}
