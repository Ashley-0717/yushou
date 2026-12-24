package com.yushou.api.admin.support;

import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;

import java.util.ArrayList;
import java.util.List;

/**
 * 应用层分页（V1 阶段管理后台数据量小，先避免引入未配置的 MyBatis-Plus 分页插件）。
 *
 * <p>语义与接口文档 2.6 保持一致：pageNum &lt; 1 按 1、pageSize 越界 A0403、
 * 请求页超过总页数时收敛到最后一页；后续数据量大时改为 DB 分页即可保持相同出入参。</p>
 */
public final class AdminPage {

    private AdminPage() {
    }

    public static <T> PageResult<T> of(List<T> all, PageQuery query) {
        PageQuery q = query == null ? new PageQuery() : query;
        q.validate();
        List<T> source = all == null ? List.of() : all;
        long total = source.size();
        int size = q.resolvedPageSize();
        int pageNum = q.clampPageNum(total);
        int from = (int) Math.min((long) (pageNum - 1) * size, total);
        int to = Math.min(from + size, source.size());
        return PageResult.of(new ArrayList<>(source.subList(from, to)), total, pageNum, size);
    }
}
