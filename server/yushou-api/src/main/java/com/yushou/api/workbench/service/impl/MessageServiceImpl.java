package com.yushou.api.workbench.service.impl;

import com.yushou.api.workbench.service.MessageService;

import com.yushou.api.framework.auth.AuthContext;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageResult;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.api.workbench.dto.NotificationView;
import com.yushou.api.workbench.dto.ReadFlagsRequest;
import com.yushou.api.workbench.dto.ReadFlagsResponse;
import com.yushou.model.entity.Notification;
import com.yushou.mapper.NotificationMapper;
import com.yushou.api.util.TimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 第六章 工作台与通知：6.3 通知列表、6.4 更新通知阅读状态。
 */
@Service
public class MessageServiceImpl implements MessageService {

    private static final Set<String> READ_STATUS = Set.of("UNREAD", "READ");
    private static final Set<String> MESSAGE_TYPES = Set.of(
            "TASK_PROGRESS", "CONFIRM_REQUIRED", "TASK_SUCCEEDED", "TASK_FAILED", "REMINDER", "SYSTEM");
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_READ_IDS = 100;

    private final NotificationMapper notificationMapper;
    private final ObjectMapper objectMapper;

    public MessageServiceImpl(NotificationMapper notificationMapper, ObjectMapper objectMapper) {
        this.notificationMapper = notificationMapper;
        this.objectMapper = objectMapper;
    }

    /** 6.3 通知列表：仅当前用户自己的通知，强制 tenant + user 过滤 */
    @Override
    public PageResult<NotificationView> list(String readStatus, String messageType,
                                             Integer pageNum, Integer pageSize,
                                             String sortBy, String sortOrder) {
        long tenantId = parseId(requireUser().tenantId(), "tenantId");
        long userId = parseId(AuthContext.get().userId(), "userId");

        if (StringUtils.hasText(readStatus) && !READ_STATUS.contains(readStatus)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid readStatus: " + readStatus);
        }
        if (StringUtils.hasText(messageType) && !MESSAGE_TYPES.contains(messageType)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid messageType: " + messageType);
        }
        if (StringUtils.hasText(sortBy) && !"createdAt".equals(sortBy)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "unsupported sortBy: " + sortBy);
        }
        boolean asc;
        if (!StringUtils.hasText(sortOrder)) {
            asc = false;
        } else if ("ASC".equalsIgnoreCase(sortOrder)) {
            asc = true;
        } else if ("DESC".equalsIgnoreCase(sortOrder)) {
            asc = false;
        } else {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid sortOrder: " + sortOrder);
        }

        // 页码 < 1 按 1 处理；pageSize 必须在 1~100
        int page = (pageNum == null || pageNum < 1) ? 1 : pageNum;
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "pageSize must be between 1 and 100");
        }

        LambdaQueryWrapper<Notification> query = new LambdaQueryWrapper<Notification>()
                .eq(Notification::getTenantId, tenantId)
                .eq(Notification::getUserId, userId)
                .isNull(Notification::getDeletedAt)
                .orderBy(true, asc, Notification::getCreatedAt)
                .orderBy(true, asc, Notification::getId);
        if (StringUtils.hasText(readStatus)) {
            query.eq(Notification::getReadStatus, readStatus);
        }
        if (StringUtils.hasText(messageType)) {
            query.eq(Notification::getMessageType, messageType);
        }

        Page<Notification> result = new Page<>(page, size);
        notificationMapper.selectPage(result, query);
        // 请求页超过总页数时返回最后一页
        if (result.getPages() > 0 && page > result.getPages()) {
            page = (int) result.getPages();
            result = new Page<>(page, size);
            notificationMapper.selectPage(result, query);
        }

        List<NotificationView> list = result.getRecords().stream().map(this::toView).toList();
        return PageResult.of(page, size, result.getTotal(), list);
    }

    /** 6.4 更新通知阅读状态：只支持置为已读；不属于当前用户的通知静默忽略 */
    @Override
    public ReadFlagsResponse markRead(ReadFlagsRequest request) {
        long tenantId = parseId(requireUser().tenantId(), "tenantId");
        long userId = parseId(AuthContext.get().userId(), "userId");
        if (request == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (!StringUtils.hasText(request.readStatus())) {
            throw new BizException(ErrorCode.PARAM_MISSING, "readStatus is required");
        }
        if (!"READ".equals(request.readStatus())) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "readStatus only supports READ");
        }
        List<String> rawIds = request.notificationIds() == null ? List.of() : request.notificationIds();
        boolean markAll = Boolean.TRUE.equals(request.markAll());
        if (markAll && !rawIds.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "notificationIds and markAll are mutually exclusive");
        }
        if (!markAll && rawIds.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "notificationIds or markAll is required");
        }
        if (rawIds.size() > MAX_READ_IDS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "notificationIds supports at most 100 ids");
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (String raw : rawIds) {
            try {
                ids.add(Long.parseLong(raw));
            } catch (Exception e) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid notificationId: " + raw);
            }
        }

        LambdaUpdateWrapper<Notification> update = new LambdaUpdateWrapper<Notification>()
                .eq(Notification::getTenantId, tenantId)
                .eq(Notification::getUserId, userId)
                .eq(Notification::getReadStatus, "UNREAD")
                .isNull(Notification::getDeletedAt)
                .set(Notification::getReadStatus, "READ")
                .set(Notification::getReadAt, OffsetDateTime.now(ZoneOffset.UTC));
        if (!markAll) {
            update.in(Notification::getId, ids);
        }
        int updated = notificationMapper.update(null, update);
        return new ReadFlagsResponse(updated);
    }

    private NotificationView toView(Notification n) {
        return new NotificationView(
                String.valueOf(n.getId()),
                nullToEmpty(n.getMessageType()),
                nullToEmpty(n.getTitle()),
                nullToEmpty(n.getContent()),
                nullToEmpty(n.getBizType()),
                n.getBizId() == null ? "" : String.valueOf(n.getBizId()),
                nullToEmpty(n.getReadStatus()),
                parseChannels(n.getChannels()),
                TimeFormat.gmt(n.getCreatedAt()),
                TimeFormat.gmt(n.getReadAt()));
    }

    private List<String> parseChannels(String channelsJson) {
        if (!StringUtils.hasText(channelsJson)) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(channelsJson);
            if (node == null || !node.isArray()) {
                return List.of();
            }
            List<String> channels = new ArrayList<>(node.size());
            node.forEach(item -> channels.add(item.asText()));
            return channels;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private UserPrincipal requireUser() {
        UserPrincipal user = AuthContext.get();
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED);
        }
        return user;
    }

    private long parseId(String raw, String field) {
        try {
            return Long.parseLong(raw);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "invalid principal: " + field);
        }
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
