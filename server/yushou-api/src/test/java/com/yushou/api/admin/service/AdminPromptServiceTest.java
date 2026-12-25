package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.impl.AdminPromptServiceImpl;
import com.yushou.mapper.EvalRunMapper;
import com.yushou.mapper.EvalSetMapper;
import com.yushou.mapper.PromptMapper;
import com.yushou.mapper.PromptVersionMapper;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.EvalRun;
import com.yushou.model.entity.EvalSet;
import com.yushou.model.entity.Prompt;
import com.yushou.model.entity.PromptVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminPromptServiceTest {

    private static final String TENANT = "1938471029384750000";
    private static final String USER = "1938471029384751001";
    private static final long TENANT_ID = 1938471029384750000L;

    private PromptMapper promptMapper;
    private PromptVersionMapper versionMapper;
    private EvalRunMapper evalRunMapper;
    private EvalSetMapper evalSetMapper;
    private AdminPromptService service;

    @BeforeEach
    void setUp() {
        promptMapper = mock(PromptMapper.class);
        versionMapper = mock(PromptVersionMapper.class);
        evalRunMapper = mock(EvalRunMapper.class);
        evalSetMapper = mock(EvalSetMapper.class);
        service = new AdminPromptServiceImpl(promptMapper, versionMapper, evalRunMapper,
                evalSetMapper, mock(AdminAuditRecorder.class));
        AuthContext.set(new UserPrincipal(USER, TENANT, "d-1", "管理员", "admin@example.com",
                Set.of("ADMIN"), Set.of(), 0));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    @Test
    void createCreatesPromptAndV1Draft() {
        when(promptMapper.selectCount(any())).thenReturn(0L);
        AdminRequests.PromptCreateRequest request = new AdminRequests.PromptCreateRequest();
        request.setCode("meeting_summary_prompt");
        request.setName("会议纪要提示词");
        request.setScene("MEETING_MINUTES");
        request.setInitialContent("请总结 {{content}}");
        AdminDtos.PromptVO vo = service.create(request);
        assertThat(vo.getActiveVersion()).isZero();
        assertThat(vo.getLatestVersion()).isEqualTo(1);

        ArgumentCaptor<PromptVersion> captor = ArgumentCaptor.forClass(PromptVersion.class);
        verify(versionMapper).insert(captor.capture());
        assertThat(captor.getValue().getVersion()).isEqualTo(1);
        assertThat(captor.getValue().getStatus()).isEqualTo("DRAFT");
        assertThat(captor.getValue().getContent()).contains("{{content}}");
    }

    @Test
    void publishRejectsEvalRunThatDidNotPass() {
        when(promptMapper.selectById(1L)).thenReturn(prompt());
        EvalRun run = new EvalRun();
        run.setTenantId(TENANT_ID);
        run.setStatus("FAILED");
        run.setPassedFlag(false);
        when(evalRunMapper.selectById(7L)).thenReturn(run);
        AdminRequests.PromptPublishRequest request = new AdminRequests.PromptPublishRequest();
        request.setEvalRunId("7");
        assertThatThrownBy(() -> service.publish("1", "2", request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0430"));
    }

    @Test
    void publishRejectsRunFromDifferentScene() {
        when(promptMapper.selectById(1L)).thenReturn(prompt());
        EvalRun run = passedRun();
        when(evalRunMapper.selectById(7L)).thenReturn(run);
        EvalSet set = new EvalSet();
        set.setScene("KNOWLEDGE_QA");
        when(evalSetMapper.selectById(any())).thenReturn(set);
        AdminRequests.PromptPublishRequest request = new AdminRequests.PromptPublishRequest();
        request.setEvalRunId("7");
        assertThatThrownBy(() -> service.publish("1", "2", request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0430"));
    }

    @Test
    void publishWithPassedRunActivatesVersion() {
        when(promptMapper.selectById(1L)).thenReturn(prompt());
        when(evalRunMapper.selectById(7L)).thenReturn(passedRun());
        EvalSet set = new EvalSet();
        set.setScene("MEETING_MINUTES");
        when(evalSetMapper.selectById(any())).thenReturn(set);
        PromptVersion target = new PromptVersion();
        target.setVersion(2);
        target.setStatus("DRAFT");
        when(versionMapper.selectOne(any())).thenReturn(target);
        when(versionMapper.selectList(any())).thenReturn(List.of());
        AdminRequests.PromptPublishRequest request = new AdminRequests.PromptPublishRequest();
        request.setEvalRunId("7");
        AdminDtos.PublicationResult result = service.publish("1", "2", request);
        assertThat(result.getActiveVersion()).isEqualTo(2);
        assertThat(result.getPublishedAt()).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
        assertThat(target.getStatus()).isEqualTo("PUBLISHED");
    }

    private static Prompt prompt() {
        Prompt p = new Prompt();
        p.setId(1L);
        p.setTenantId(TENANT_ID);
        p.setScene("MEETING_MINUTES");
        p.setActiveVersion(0);
        p.setLatestVersion(2);
        return p;
    }

    private static EvalRun passedRun() {
        EvalRun run = new EvalRun();
        run.setTenantId(TENANT_ID);
        run.setStatus("SUCCEEDED");
        run.setPassedFlag(true);
        run.setEvalSetId(3L);
        run.setTarget("{}");
        return run;
    }
}
