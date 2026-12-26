package com.yushou.mapper.condition;

import java.time.OffsetDateTime;

/**
 * 10.2 会议列表查询条件：{@code MeetingMapper.countVisible} 与 {@code selectVisiblePage} 共用，
 * 保证两条 SQL 的过滤条件只有一个参数来源。
 *
 * <p>{@code limit / offset} 只在分页查询时使用，可通过 {@link #withPage(int, long)} 在 count 之后补齐。</p>
 */
public record MeetingListCondition(
        long tenantId,
        long userId,
        String userIdText,
        String keywordPattern,
        String status,
        OffsetDateTime startFrom,
        OffsetDateTime startTo,
        String sortBy,
        boolean asc,
        int limit,
        long offset) {

    /** 返回同一组过滤条件下带分页参数的新条件对象。 */
    public MeetingListCondition withPage(int pageSize, long pageOffset) {
        return new MeetingListCondition(tenantId, userId, userIdText, keywordPattern, status,
                startFrom, startTo, sortBy, asc, pageSize, pageOffset);
    }
}
