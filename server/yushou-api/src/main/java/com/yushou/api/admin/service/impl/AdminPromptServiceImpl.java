package com.yushou.api.admin.service.impl;

import com.yushou.api.admin.service.AdminPromptService;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.mapper.EvalRunMapper;
import com.yushou.mapper.EvalSetMapper;
import com.yushou.mapper.PromptMapper;
import com.yushou.mapper.PromptVersionMapper;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.admin.support.AdminAuthSupport;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.AdminIds;
import com.yushou.api.admin.support.AdminJson;
import com.yushou.api.admin.support.AdminPage;
import com.yushou.api.admin.support.AdminTime;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.EvalRun;
import com.yushou.model.entity.EvalSet;
import com.yushou.model.entity.Prompt;
import com.yushou.model.entity.PromptVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 15.5 Prompt 管理（5 端点）。 */
@Service
@RequiredArgsConstructor
public class AdminPromptServiceImpl implements AdminPromptService {

    private final PromptMapper promptMapper;
    private final PromptVersionMapper versionMapper;
    private final EvalRunMapper evalRunMapper;
    private final EvalSetMapper evalSetMapper;
    private final AdminAuditRecorder audit;

    @Override
    public PageResult<AdminDtos.PromptVO> list(String scene, String keyword, PageQuery query) {
        long tenantId = AdminAuthSupport.tenantId();
        List<Prompt> rows = promptMapper.selectList(new LambdaQueryWrapper<Prompt>()
                .eq(Prompt::getTenantId, tenantId)
                .eq(scene != null && !scene.isBlank(), Prompt::getScene, scene)
                .and(keyword != null && !keyword.isBlank(), w -> w
                        .like(Prompt::getName, keyword).or().like(Prompt::getCode, keyword))
                .orderByDesc(Prompt::getUpdatedAt));
        return AdminPage.of(rows.stream().map(this::toVO).toList(), query);
    }

    /** 创建 Prompt 及 v1（DRAFT），code 全局唯一。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AdminDtos.PromptVO create(AdminRequests.PromptCreateRequest request) {
        if (request == null || request.getName() == null || request.getName().isBlank()) {
            throw BizException.paramMissing("name is required");
        }
        if (!AdminCodes.isValidPromptCode(request.getCode())) {
            throw BizException.paramInvalid("prompt code must match ^[a-z][a-z0-9_]{2,63}$");
        }
        if (request.getScene() == null || request.getScene().isBlank()) {
            throw BizException.paramMissing("scene is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        Long duplicate = promptMapper.selectCount(new LambdaQueryWrapper<Prompt>()
                .eq(Prompt::getTenantId, tenantId).eq(Prompt::getCode, request.getCode()));
        if (duplicate != null && duplicate > 0) {
            throw BizException.of(ErrorCode.IDEMPOTENCY_CONFLICT, "prompt code already exists: " + request.getCode());
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        long promptId = IdWorker.getId();
        Prompt prompt = new Prompt();
        prompt.setId(promptId);
        prompt.setTenantId(tenantId);
        prompt.setCode(request.getCode());
        prompt.setName(request.getName().trim());
        prompt.setScene(request.getScene());
        prompt.setDescription(request.getDescription() == null ? "" : request.getDescription());
        prompt.setActiveVersion(0);
        prompt.setLatestVersion(1);
        prompt.setCreatedBy(AdminAuthSupport.userId());
        prompt.setCreatedAt(now);
        prompt.setUpdatedAt(now);
        promptMapper.insert(prompt);

        PromptVersion v1 = new PromptVersion();
        v1.setId(IdWorker.getId());
        v1.setTenantId(tenantId);
        v1.setPromptId(promptId);
        v1.setVersion(1);
        v1.setContent(request.getInitialContent() == null ? "" : request.getInitialContent());
        v1.setVariables(AdminJson.stringify(List.of()));
        v1.setStatus("DRAFT");
        v1.setChangelog("initial draft");
        v1.setCreatedBy(AdminAuthSupport.userId());
        v1.setCreatedByName(AdminAuthSupport.principal().name());
        v1.setCreatedAt(now);
        versionMapper.insert(v1);
        audit.record("PROMPT_CREATE", "prompt", String.valueOf(promptId));
        return toVO(prompt);
    }

    /** 版本列表，按 version 倒序。 */
    @Override
    public List<AdminDtos.PromptVersionVO> versions(String promptId, String status) {
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(promptId, "promptId");
        requirePrompt(id, tenantId);
        if (status != null && !status.isBlank() && !AdminCodes.PROMPT_VERSION_STATUS.contains(status)) {
            throw BizException.paramInvalid("invalid version status: " + status);
        }
        return versionMapper.selectList(new LambdaQueryWrapper<PromptVersion>()
                        .eq(PromptVersion::getTenantId, tenantId)
                        .eq(PromptVersion::getPromptId, id)
                        .eq(status != null && !status.isBlank(), PromptVersion::getStatus, status)
                        .orderByDesc(PromptVersion::getVersion))
                .stream().map(this::toVersionVO).toList();
    }

    /** 创建新 DRAFT 版本，不影响线上。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AdminDtos.PromptVersionVO createVersion(String promptId, AdminRequests.PromptVersionCreateRequest request) {
        if (request == null || request.getContent() == null || request.getContent().isBlank()) {
            throw BizException.paramMissing("content is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(promptId, "promptId");
        Prompt prompt = requirePrompt(id, tenantId);
        int nextVersion = (prompt.getLatestVersion() == null ? 0 : prompt.getLatestVersion()) + 1;
        if (request.getBasedOnVersion() != null) {
            Long exists = versionMapper.selectCount(new LambdaQueryWrapper<PromptVersion>()
                    .eq(PromptVersion::getPromptId, id).eq(PromptVersion::getVersion, request.getBasedOnVersion()));
            if (exists == null || exists == 0) {
                throw BizException.paramInvalid("basedOnVersion not found: " + request.getBasedOnVersion());
            }
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        PromptVersion version = new PromptVersion();
        version.setId(IdWorker.getId());
        version.setTenantId(tenantId);
        version.setPromptId(id);
        version.setVersion(nextVersion);
        version.setContent(request.getContent());
        version.setVariables(AdminJson.stringify(request.getVariables() == null ? List.of() : request.getVariables()));
        version.setStatus("DRAFT");
        version.setChangelog(request.getChangelog() == null ? "" : request.getChangelog());
        version.setCreatedBy(AdminAuthSupport.userId());
        version.setCreatedByName(AdminAuthSupport.principal().name());
        version.setCreatedAt(now);
        versionMapper.insert(version);
        prompt.setLatestVersion(nextVersion);
        prompt.setUpdatedAt(now);
        promptMapper.updateById(prompt);
        audit.record("PROMPT_VERSION_CREATE", "prompt_version", String.valueOf(version.getId()));
        return toVersionVO(version);
    }

    /**
     * 发布门禁：evalRunId 必须是该 Prompt 对应场景评测集的通过运行（SUCCEEDED 且 passedFlag=true），
     * 否则 A0430；发布后原 PUBLISHED 转 ARCHIVED，可重新发布旧版本实现回滚（NFR-17）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AdminDtos.PublicationResult publish(String promptId, String versionValue,
                                                AdminRequests.PromptPublishRequest request) {
        if (request == null || request.getEvalRunId() == null || request.getEvalRunId().isBlank()) {
            throw BizException.paramMissing("evalRunId is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(promptId, "promptId");
        int version;
        try {
            version = Integer.parseInt(versionValue);
        } catch (NumberFormatException e) {
            throw BizException.paramInvalid("invalid version: " + versionValue);
        }
        Prompt prompt = requirePrompt(id, tenantId);
        long runId = AdminIds.require(request.getEvalRunId(), "evalRunId");
        EvalRun run = evalRunMapper.selectById(runId);
        if (run == null || !Objects.equals(run.getTenantId(), tenantId)
                || !"SUCCEEDED".equals(run.getStatus()) || !Boolean.TRUE.equals(run.getPassedFlag())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "evalRun is not a passed run for this prompt scene");
        }
        EvalSet evalSet = evalSetMapper.selectById(run.getEvalSetId());
        if (evalSet == null || !Objects.equals(evalSet.getScene(), prompt.getScene())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "evalRun scene does not match prompt scene");
        }
        Map<String, Object> target = AdminJson.objectMap(run.getTarget());
        if (!target.isEmpty() && target.get("promptId") != null
                && !String.valueOf(id).equals(String.valueOf(target.get("promptId")))) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "evalRun target is another prompt");
        }
        PromptVersion targetVersion = versionMapper.selectOne(new LambdaQueryWrapper<PromptVersion>()
                .eq(PromptVersion::getPromptId, id).eq(PromptVersion::getVersion, version).last("LIMIT 1"));
        if (targetVersion == null) {
            throw BizException.notFound("prompt version not found: " + version);
        }
        if (!List.of("DRAFT", "ARCHIVED").contains(targetVersion.getStatus())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "version is already published: " + version);
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String operator = AdminAuthSupport.principal().name();
        long operatorId = AdminAuthSupport.userId();
        for (PromptVersion pv : versionMapper.selectList(new LambdaQueryWrapper<PromptVersion>()
                .eq(PromptVersion::getPromptId, id).eq(PromptVersion::getStatus, "PUBLISHED"))) {
            pv.setStatus("ARCHIVED");
            versionMapper.updateById(pv);
        }
        targetVersion.setStatus("PUBLISHED");
        targetVersion.setPublishedAt(now);
        targetVersion.setPublishedBy(operatorId);
        targetVersion.setPublishedByName(operator);
        versionMapper.updateById(targetVersion);
        prompt.setActiveVersion(version);
        prompt.setUpdatedAt(now);
        promptMapper.updateById(prompt);
        audit.record("PROMPT_PUBLISH", "prompt", promptId);

        AdminDtos.PublicationResult result = new AdminDtos.PublicationResult();
        result.setPromptId(String.valueOf(id));
        result.setActiveVersion(version);
        result.setPublishedAt(AdminTime.format(now));
        return result;
    }

    private Prompt requirePrompt(long id, long tenantId) {
        Prompt prompt = promptMapper.selectById(id);
        if (prompt == null || !Objects.equals(prompt.getTenantId(), tenantId)) {
            throw BizException.notFound("prompt not found: " + id);
        }
        return prompt;
    }

    private AdminDtos.PromptVO toVO(Prompt p) {
        AdminDtos.PromptVO vo = new AdminDtos.PromptVO();
        vo.setPromptId(String.valueOf(p.getId()));
        vo.setCode(p.getCode());
        vo.setName(p.getName());
        vo.setScene(p.getScene());
        vo.setDescription(p.getDescription());
        vo.setActiveVersion(p.getActiveVersion() == null ? 0 : p.getActiveVersion());
        vo.setLatestVersion(p.getLatestVersion() == null ? 0 : p.getLatestVersion());
        vo.setUpdatedAt(AdminTime.format(p.getUpdatedAt()));
        return vo;
    }

    private AdminDtos.PromptVersionVO toVersionVO(PromptVersion v) {
        AdminDtos.PromptVersionVO vo = new AdminDtos.PromptVersionVO();
        vo.setVersion(v.getVersion());
        vo.setContent(v.getContent());
        vo.setVariables(AdminJson.objectList(v.getVariables()));
        vo.setStatus(v.getStatus());
        vo.setChangelog(v.getChangelog());
        vo.setCreatedBy(v.getCreatedBy() == null ? null : String.valueOf(v.getCreatedBy()));
        vo.setCreatedByName(v.getCreatedByName());
        vo.setCreatedAt(AdminTime.format(v.getCreatedAt()));
        vo.setPublishedAt(AdminTime.format(v.getPublishedAt()));
        vo.setPublishedBy(v.getPublishedBy() == null ? null : String.valueOf(v.getPublishedBy()));
        vo.setPublishedByName(v.getPublishedByName());
        return vo;
    }
}
