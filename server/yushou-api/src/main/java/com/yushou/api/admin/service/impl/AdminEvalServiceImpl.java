package com.yushou.api.admin.service.impl;

import com.yushou.api.admin.service.AdminEvalService;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.mapper.EvalItemMapper;
import com.yushou.mapper.EvalRunMapper;
import com.yushou.mapper.EvalSetMapper;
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
import com.yushou.model.entity.EvalItem;
import com.yushou.model.entity.EvalRun;
import com.yushou.model.entity.EvalSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 15.8 评测管理（4 端点）。 */
@Service
@RequiredArgsConstructor
public class AdminEvalServiceImpl implements AdminEvalService {

    private final EvalSetMapper setMapper;
    private final EvalItemMapper itemMapper;
    private final EvalRunMapper runMapper;
    private final AdminAuditRecorder audit;

    @Override
    public PageResult<AdminDtos.EvalSetVO> sets(String scene, String keyword, PageQuery query) {
        long tenantId = AdminAuthSupport.tenantId();
        List<EvalSet> rows = setMapper.selectList(new LambdaQueryWrapper<EvalSet>()
                .eq(EvalSet::getTenantId, tenantId)
                .eq(scene != null && !scene.isBlank(), EvalSet::getScene, scene)
                .and(keyword != null && !keyword.isBlank(), w -> w
                        .like(EvalSet::getName, keyword).or().like(EvalSet::getDescription, keyword))
                .orderByDesc(EvalSet::getCreatedAt));
        return AdminPage.of(rows.stream().map(this::toSetVO).toList(), query);
    }

    /** 创建评测集及 1~200 条题目（用于 77 条验收题与后续回流扩充）。 */
    @Override
    public AdminDtos.EvalSetVO createSet(AdminRequests.EvalSetCreateRequest request) {
        if (request == null || request.getName() == null || request.getName().isBlank()) {
            throw BizException.paramMissing("name is required");
        }
        if (request.getScene() == null || request.getScene().isBlank()) {
            throw BizException.paramMissing("scene is required");
        }
        if (request.getItems() == null || request.getItems().isEmpty() || request.getItems().size() > 200) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "items must contain 1~200 entries");
        }
        long tenantId = AdminAuthSupport.tenantId();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        long setId = IdWorker.getId();
        EvalSet set = new EvalSet();
        set.setId(setId);
        set.setTenantId(tenantId);
        set.setName(request.getName().trim());
        set.setScene(request.getScene());
        set.setDescription(request.getDescription() == null ? "" : request.getDescription());
        set.setItemCount(request.getItems().size());
        set.setCreatedBy(AdminAuthSupport.userId());
        set.setCreatedAt(now);
        set.setUpdatedAt(now);
        setMapper.insert(set);
        int seq = 1;
        for (Map<String, Object> item : request.getItems()) {
            EvalItem entity = new EvalItem();
            entity.setId(IdWorker.getId());
            entity.setTenantId(tenantId);
            entity.setEvalSetId(setId);
            entity.setSeq(seq++);
            entity.setInput(item.get("input") == null ? "" : String.valueOf(item.get("input")));
            entity.setExpectedOutput(str(item.get("expectedOutput")));
            entity.setCriteria(str(item.get("criteria")));
            entity.setKbIds(AdminJson.stringify(item.get("knowledgeBaseIds")));
            entity.setCreatedAt(now);
            itemMapper.insert(entity);
        }
        audit.record("EVAL_SET_CREATE", "eval_set", String.valueOf(setId));
        return toSetVO(set);
    }

    /** 创建异步评测任务，响应 202 {runId, status:PENDING}。 */
    @Override
    public AdminDtos.EvalRunCreated createRun(AdminRequests.EvalRunCreateRequest request) {
        if (request == null || request.getEvalSetId() == null || request.getEvalSetId().isBlank()) {
            throw BizException.paramMissing("evalSetId is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        long setId = AdminIds.require(request.getEvalSetId(), "evalSetId");
        EvalSet set = setMapper.selectById(setId);
        if (set == null || !Objects.equals(set.getTenantId(), tenantId)) {
            throw BizException.notFound("eval set not found: " + request.getEvalSetId());
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        EvalRun run = new EvalRun();
        run.setId(IdWorker.getId());
        run.setTenantId(tenantId);
        run.setEvalSetId(setId);
        run.setStatus("PENDING");
        run.setTarget(AdminJson.stringify(request.getTarget()));
        run.setTotal(set.getItemCount() == null ? 0 : set.getItemCount());
        run.setPassed(0);
        run.setPassedFlag(false);
        run.setMetrics(AdminJson.stringify(Map.of()));
        run.setFailureSamples(AdminJson.stringify(List.of()));
        run.setNote(request.getNote());
        run.setCreatedBy(AdminAuthSupport.userId());
        run.setCreatedAt(now);
        runMapper.insert(run);
        audit.record("EVAL_RUN_CREATE", "eval_run", String.valueOf(run.getId()));

        AdminDtos.EvalRunCreated created = new AdminDtos.EvalRunCreated();
        created.setRunId(String.valueOf(run.getId()));
        created.setStatus(run.getStatus());
        return created;
    }

    /** 运行中 failureSamples 返回 []（实体为空时本身就返回空数组）。 */
    @Override
    public AdminDtos.EvalRunVO run(String runId) {
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(runId, "runId");
        EvalRun run = runMapper.selectById(id);
        if (run == null || !Objects.equals(run.getTenantId(), tenantId)) {
            throw BizException.notFound("eval run not found: " + runId);
        }
        EvalSet set = setMapper.selectById(run.getEvalSetId());
        AdminDtos.EvalRunVO vo = new AdminDtos.EvalRunVO();
        vo.setRunId(String.valueOf(run.getId()));
        vo.setEvalSetId(run.getEvalSetId() == null ? null : String.valueOf(run.getEvalSetId()));
        vo.setEvalSetName(set == null ? null : set.getName());
        vo.setStatus(run.getStatus());
        vo.setTotal(run.getTotal());
        vo.setPassed(run.getPassed());
        vo.setPassRate(run.getPassRate() == null ? null : run.getPassRate().toPlainString());
        vo.setPassedFlag(run.getPassedFlag());
        vo.setMetrics(AdminJson.objectMap(run.getMetrics()));
        vo.setStartedAt(AdminTime.format(run.getStartedAt()));
        vo.setFinishedAt(AdminTime.format(run.getFinishedAt()));
        vo.setFailureSamples("SUCCEEDED".equals(run.getStatus()) || "FAILED".equals(run.getStatus())
                ? AdminJson.objectList(run.getFailureSamples()) : List.of());
        vo.setCreatedBy(run.getCreatedBy() == null ? null : String.valueOf(run.getCreatedBy()));
        return vo;
    }

    private AdminDtos.EvalSetVO toSetVO(EvalSet s) {
        AdminDtos.EvalSetVO vo = new AdminDtos.EvalSetVO();
        vo.setEvalSetId(String.valueOf(s.getId()));
        vo.setName(s.getName());
        vo.setScene(s.getScene());
        vo.setDescription(s.getDescription());
        vo.setItemCount(s.getItemCount());
        vo.setCreatedAt(AdminTime.format(s.getCreatedAt()));
        vo.setUpdatedAt(AdminTime.format(s.getUpdatedAt()));
        return vo;
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
