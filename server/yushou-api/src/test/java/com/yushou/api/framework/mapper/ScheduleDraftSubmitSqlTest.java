package com.yushou.api.framework.mapper;

import com.yushou.mapper.ConfirmationCommandMapper;
import com.yushou.mapper.ScheduleDraftMapper;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 防回归：11.3 提交去重依赖的确认单复用查询与草稿行锁 SQL 必须保持可渲染、占位符完整。
 */
class ScheduleDraftSubmitSqlTest {

    @Test
    void selectActiveByPayloadFieldFiltersUnfinishedUnexpiredConfirmation() {
        Configuration configuration = new Configuration();
        configuration.addMapper(ConfirmationCommandMapper.class);
        MappedStatement statement = configuration.getMappedStatement(
                ConfirmationCommandMapper.class.getName() + ".selectActiveByPayloadField");
        Map<String, Object> params = new HashMap<>();
        params.put("tenantId", 7L);
        params.put("confirmationType", "CALENDAR_CREATE");
        params.put("requestedBy", 1001L);
        params.put("payloadField", "draftId");
        params.put("payloadValue", "5001");
        params.put("now", OffsetDateTime.of(2026, 12, 26, 6, 0, 0, 0, ZoneOffset.UTC));

        BoundSql boundSql = statement.getBoundSql(params);

        assertThat(boundSql.getSql())
                .contains("FROM confirmation")
                .contains("confirmation_type = ?")
                .contains("requested_by = ?")
                .contains("status IN ('PENDING', 'EXECUTING')")
                .contains("expires_at > ?")
                .containsPattern("payload ->> CAST\\(\\? AS text\\) = CAST\\(\\? AS text\\)")
                .contains("ORDER BY created_at DESC, id DESC")
                .contains("LIMIT 1");
        assertThat(boundSql.getParameterMappings())
                .extracting(ParameterMapping::getProperty)
                .containsExactly("tenantId", "confirmationType", "requestedBy", "now",
                        "payloadField", "payloadValue");
    }

    @Test
    void lockActiveLocksDraftRowForUpdate() {
        Configuration configuration = new Configuration();
        configuration.addMapper(ScheduleDraftMapper.class);
        MappedStatement statement = configuration.getMappedStatement(
                ScheduleDraftMapper.class.getName() + ".lockActive");

        BoundSql boundSql = statement.getBoundSql(Map.of("tenantId", 7L, "id", 5001L));

        assertThat(boundSql.getSql())
                .contains("SELECT id FROM schedule_draft")
                .contains("tenant_id = ?")
                .contains("id = ?")
                .contains("FOR UPDATE");
        assertThat(boundSql.getParameterMappings())
                .extracting(ParameterMapping::getProperty)
                .containsExactly("tenantId", "id");
    }
}
