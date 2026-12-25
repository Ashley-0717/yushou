package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.service.impl.AdminAuditServiceImpl;
import com.yushou.mapper.AuditLogMapper;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.AuditLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminAuditServiceTest {

    private static final String TENANT = "1938471029384750000";
    private static final String USER = "1938471029384751001";
    private static final long TENANT_ID = 1938471029384750000L;

    private AuditLogMapper mapper;
    private AdminAuditService service;

    @BeforeEach
    void setUp() {
        mapper = mock(AuditLogMapper.class);
        service = new AdminAuditServiceImpl(mapper, mock(AdminAuditRecorder.class));
        AuthContext.set(new UserPrincipal(USER, TENANT, "d-1", "审计员", "audit@example.com",
                Set.of("AUDITOR"), Set.of(), 0));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    @Test
    void rangeOver90DaysReturnsA0403() {
        assertThatThrownBy(() -> service.query(null, null, null, null, null, null,
                "2026-01-01 00:00:00", "2026-12-01 00:00:00", PageQuery.of(1, 20)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0403"));
    }

    @Test
    void illegalSortByReturnsA0402() {
        PageQuery q = PageQuery.of(1, 20);
        q.setSortBy("unknownField");
        assertThatThrownBy(() -> service.query(null, null, null, null, null, null, null, null, q))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0402"));
    }

    @Test
    void queryReturnsUnifiedPageWithDesensitizedFields() {
        AuditLog log = new AuditLog();
        log.setId(11L);
        log.setTenantId(TENANT_ID);
        log.setAction("PROMPT_PUBLISH");
        log.setResult("SUCCESS");
        log.setRoleCodes("[\"AUDITOR\"]");
        log.setOccurredAt(OffsetDateTime.now(ZoneOffset.UTC));
        when(mapper.selectList(any())).thenReturn(List.of(log));
        PageQuery q = PageQuery.of(1, 20);
        q.setSortBy("occurredAt");
        PageResult<AdminDtos.AuditLogVO> page = service.query(null, null, null, null, null,
                null, null, null, q);
        assertThat(page.getTotal()).isEqualTo(1);
        AdminDtos.AuditLogVO vo = page.getList().get(0);
        assertThat(vo.getAuditId()).isEqualTo("11");
        assertThat(vo.getRoleCodes()).containsExactly("AUDITOR");
        assertThat(vo.getOccurredAt()).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
    }

    @Test
    void missingAuditLogReturnsA0420() {
        when(mapper.selectById(any())).thenReturn(null);
        assertThatThrownBy(() -> service.get("999"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0420"));
    }
}
