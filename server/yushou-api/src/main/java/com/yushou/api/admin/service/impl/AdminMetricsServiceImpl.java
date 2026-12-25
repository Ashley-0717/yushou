package com.yushou.api.admin.service.impl;

import com.yushou.api.admin.service.AdminMetricsService;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.AuditLogMapper;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.MessageFeedbackMapper;
import com.yushou.mapper.ModelCallLogMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.api.admin.support.AdminAuthSupport;
import com.yushou.api.admin.support.AdminTime;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Confirmation;
import com.yushou.model.entity.ModelCallLog;
import com.yushou.model.entity.Task;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 15.9 运营概览（需 admin:metrics:read，按角色返回汇总粒度）。
 *
 * <p>指标口径与埋点一致，可按任务下钻（FR-ADM-007、AC-13）；时间范围按 GMT 返回，
 * 界面按本地时区展示。V1 阶段直接基于业务表聚合，后续数据量增大时改物化视图/时序表。</p>
 */
@Service
@RequiredArgsConstructor
public class AdminMetricsServiceImpl implements AdminMetricsService {

    private final TaskMapper taskMapper;
    private final AppUserMapper appUserMapper;
    private final ConfirmationMapper confirmationMapper;
    private final ModelCallLogMapper modelCallLogMapper;
    private final AuditLogMapper auditLogMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper documentChunkMapper;
    private final MessageFeedbackMapper messageFeedbackMapper;

    @Override
    public AdminDtos.MetricsOverviewVO overview(String period, String deptId) {
        int days = parsePeriod(period);
        long tenantId = AdminAuthSupport.tenantId();
        OffsetDateTime end = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime start = end.minusDays(days);
        Set<Long> deptUsers = deptId == null || deptId.isBlank() ? null : userIdsOfDept(tenantId, deptId);

        List<Task> tasks = taskMapper.selectList(new LambdaQueryWrapper<Task>()
                .eq(Task::getTenantId, tenantId)
                .ge(Task::getCreatedAt, start).le(Task::getCreatedAt, end));
        if (deptUsers != null) {
            tasks = tasks.stream().filter(t -> t.getUserId() != null && deptUsers.contains(t.getUserId())).toList();
        }
        long totalUsers = count(appUserMapper.selectCount(new LambdaQueryWrapper<AppUser>()
                .eq(AppUser::getTenantId, tenantId)
                .eq(deptUsers != null, AppUser::getDeptId, deptId == null ? null : Long.parseLong(deptId))));
        long activeUsers = tasks.stream().filter(t -> t.getUserId() != null)
                .map(Task::getUserId).distinct().count();
        long succeeded = tasks.stream().filter(t -> "SUCCEEDED".equals(t.getStatus())).count();
        long takenOver = tasks.stream().filter(t -> Boolean.TRUE.equals(t.getTakenOverFlag())).count();
        long elapsedSum = tasks.stream().filter(t -> t.getElapsedMs() != null)
                .mapToLong(Task::getElapsedMs).sum();
        long elapsedCount = tasks.stream().filter(t -> t.getElapsedMs() != null).count();

        List<Map<String, Object>> sceneUsage = new ArrayList<>();
        Map<String, Long> byScene = tasks.stream().filter(t -> t.getScene() != null)
                .collect(Collectors.groupingBy(Task::getScene, HashMap::new, Collectors.counting()));
        byScene.forEach((scene, count) -> sceneUsage.add(Map.of("scene", scene, "count", count)));
        sceneUsage.sort((a, b) -> Long.compare((Long) b.get("count"), (Long) a.get("count")));

        List<ModelCallLog> calls = modelCallLogMapper.selectList(new LambdaQueryWrapper<ModelCallLog>()
                .eq(ModelCallLog::getTenantId, tenantId)
                .ge(ModelCallLog::getCreatedAt, start).le(ModelCallLog::getCreatedAt, end));
        long modelCostCent = calls.stream().filter(c -> c.getCostCent() != null)
                .mapToLong(c -> c.getCostCent().longValue()).sum();
        long tokenTotal = calls.stream().filter(c -> c.getTotalTokens() != null)
                .mapToLong(ModelCallLog::getTotalTokens).sum();

        long auditTotal = count(auditLogMapper.selectCount(new LambdaQueryWrapper<com.yushou.model.entity.AuditLog>()
                .eq(com.yushou.model.entity.AuditLog::getTenantId, tenantId)
                .ge(com.yushou.model.entity.AuditLog::getOccurredAt, start)));
        long auditSuccess = count(auditLogMapper.selectCount(new LambdaQueryWrapper<com.yushou.model.entity.AuditLog>()
                .eq(com.yushou.model.entity.AuditLog::getTenantId, tenantId)
                .eq(com.yushou.model.entity.AuditLog::getResult, "SUCCESS")
                .ge(com.yushou.model.entity.AuditLog::getOccurredAt, start)));

        Map<String, Object> knowledge = new LinkedHashMap<>();
        knowledge.put("kbCount", count(knowledgeBaseMapper.selectCount(new LambdaQueryWrapper<com.yushou.model.entity.KnowledgeBase>()
                .eq(com.yushou.model.entity.KnowledgeBase::getTenantId, tenantId))));
        knowledge.put("documentCount", count(documentMapper.selectCount(new LambdaQueryWrapper<com.yushou.model.entity.Document>()
                .eq(com.yushou.model.entity.Document::getTenantId, tenantId))));
        knowledge.put("chunkCount", count(documentChunkMapper.selectCount(new LambdaQueryWrapper<com.yushou.model.entity.DocumentChunk>()
                .eq(com.yushou.model.entity.DocumentChunk::getTenantId, tenantId))));
        long dislikes = count(messageFeedbackMapper.selectCount(new LambdaQueryWrapper<com.yushou.model.entity.MessageFeedback>()
                .eq(com.yushou.model.entity.MessageFeedback::getTenantId, tenantId)
                .eq(com.yushou.model.entity.MessageFeedback::getFeedbackType, "DISLIKE")));
        long feedbackTotal = count(messageFeedbackMapper.selectCount(new LambdaQueryWrapper<com.yushou.model.entity.MessageFeedback>()
                .eq(com.yushou.model.entity.MessageFeedback::getTenantId, tenantId)));
        knowledge.put("dislikeRate", rate(dislikes, feedbackTotal));

        AdminDtos.MetricsOverviewVO vo = new AdminDtos.MetricsOverviewVO();
        vo.setPeriodStart(AdminTime.format(start));
        vo.setPeriodEnd(AdminTime.format(end));
        vo.setActiveUsers(activeUsers);
        vo.setTotalUsers(totalUsers);
        vo.setTaskTotal((long) tasks.size());
        vo.setTaskCompletionRate(rate(succeeded, tasks.size()));
        vo.setAvgTaskElapsedMs(elapsedCount == 0 ? 0L : elapsedSum / elapsedCount);
        vo.setHumanTakeoverRate(rate(takenOver, tasks.size()));
        vo.setPendingConfirmationCount(count(confirmationMapper.selectCount(new LambdaQueryWrapper<Confirmation>()
                .eq(Confirmation::getTenantId, tenantId).eq(Confirmation::getStatus, "PENDING"))));
        vo.setSceneUsage(sceneUsage);
        vo.setModelCostCent(modelCostCent);
        vo.setTokenTotal(tokenTotal);
        vo.setApiSuccessRate(rate(auditSuccess, auditTotal));
        vo.setKnowledge(knowledge);
        return vo;
    }

    private int parsePeriod(String period) {
        if (period == null || period.isBlank() || "7d".equals(period)) {
            return 7;
        }
        if ("30d".equals(period)) {
            return 30;
        }
        throw BizException.paramInvalid("invalid period: " + period + " (expected 7d or 30d)");
    }

    private Set<Long> userIdsOfDept(long tenantId, String deptId) {
        long dept;
        try {
            dept = Long.parseLong(deptId);
        } catch (NumberFormatException e) {
            throw BizException.paramInvalid("invalid deptId: " + deptId);
        }
        return appUserMapper.selectList(new LambdaQueryWrapper<AppUser>()
                        .eq(AppUser::getTenantId, tenantId).eq(AppUser::getDeptId, dept)).stream()
                .map(AppUser::getId).collect(Collectors.toSet());
    }

    private static long count(Long value) {
        return value == null ? 0L : value;
    }

    /** DecimalString：4 位小数，分母为 0 时返回 0.0000。 */
    private static String rate(long numerator, long denominator) {
        if (denominator <= 0) {
            return "0.0000";
        }
        return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator), 4, RoundingMode.HALF_UP)
                .toPlainString();
    }
}
