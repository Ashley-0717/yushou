package com.yushou.api.modules.schedule.job;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.mapper.NotificationMapper;
import com.yushou.mapper.ScheduleMapper;
import com.yushou.mapper.ScheduleReminderLogMapper;
import com.yushou.model.entity.Notification;
import com.yushou.model.entity.Schedule;
import com.yushou.model.entity.ScheduleReminderLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 日程提醒定时任务：按日程 reminder_minutes 在开始前对应分钟写入站内通知（消息通知，message_type=REMINDER）。
 *
 * <p>每分钟扫描未来即将开始且未结束的 ACTIVE 日程；对组织者与未拒绝的参会人发送。
 * 通过 schedule_reminder_log 唯一键（日程/用户/提前分钟数/提醒时刻）去重，多实例并发也只会发一条；
 * 改期后提醒时刻变化会按新时刻重新提醒。任务异常只记日志，不影响主流程。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduleReminderJob {

    /** 最大提前提醒分钟数（与 ScheduleServiceImpl.MAX_REMINDER_MINUTES 保持一致）。 */
    private static final int MAX_REMINDER_MINUTES = 1440;
    /** 允许的调度延迟窗口：提醒时刻超过该窗口仍未发送（如服务停机）则跳过，避免事后补发。 */
    private static final int GRACE_MINUTES = 5;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final int MAX_TITLE_LENGTH = 128;
    private static final int MAX_CONTENT_LENGTH = 500;

    private final ScheduleMapper scheduleMapper;
    private final ScheduleReminderLogMapper reminderLogMapper;
    private final NotificationMapper notificationMapper;
    private final ObjectMapper objectMapper;

    @Scheduled(cron = "${yushou.schedule.reminder-cron:0 * * * * *}")
    public void scan() {
        try {
            scan(OffsetDateTime.now(ZoneOffset.UTC));
        } catch (RuntimeException e) {
            log.warn("schedule reminder scan failed: {}", e.getClass().getSimpleName());
        }
    }

    /** 扫描当前时刻应发送的日程提醒。 */
    public void scan(OffsetDateTime now) {
        OffsetDateTime until = now.plusMinutes(MAX_REMINDER_MINUTES + 1L);
        List<Schedule> schedules = scheduleMapper.selectForReminder(now, until);
        if (schedules == null || schedules.isEmpty()) {
            return;
        }
        int sent = 0;
        for (Schedule schedule : schedules) {
            if (schedule == null || schedule.getStartTime() == null || schedule.getTenantId() == null) {
                continue;
            }
            List<Integer> reminderMinutes = parseReminderMinutes(schedule.getReminderMinutes());
            if (reminderMinutes.isEmpty()) {
                continue;
            }
            List<Long> recipients = resolveRecipients(schedule);
            if (recipients.isEmpty()) {
                continue;
            }
            for (Integer minutes : reminderMinutes) {
                if (minutes == null || minutes < 0 || minutes > MAX_REMINDER_MINUTES) {
                    continue;
                }
                OffsetDateTime remindAt = schedule.getStartTime().minusMinutes(minutes);
                if (remindAt.isAfter(now) || remindAt.isBefore(now.minusMinutes(GRACE_MINUTES))) {
                    continue;
                }
                for (Long userId : recipients) {
                    if (sendOnce(schedule, userId, minutes, remindAt, now)) {
                        sent++;
                    }
                }
            }
        }
        if (sent > 0) {
            log.info("schedule reminders sent: {}", sent);
        }
    }

    private boolean sendOnce(Schedule schedule, Long userId, int minutes, OffsetDateTime remindAt,
                             OffsetDateTime now) {
        ScheduleReminderLog entry = new ScheduleReminderLog();
        entry.setId(SnowflakeIdGenerator.nextId());
        entry.setTenantId(schedule.getTenantId());
        entry.setScheduleId(schedule.getId());
        entry.setUserId(userId);
        entry.setMinutesBefore(minutes);
        entry.setRemindAt(remindAt);
        entry.setCreatedAt(now);
        int inserted = reminderLogMapper.insertIgnore(entry);
        if (inserted <= 0) {
            return false;
        }
        String title = nullToEmpty(schedule.getTitle());
        Notification notification = new Notification();
        notification.setTenantId(schedule.getTenantId());
        notification.setUserId(userId);
        notification.setMessageType("REMINDER");
        notification.setTitle(truncate("日程提醒：" + title, MAX_TITLE_LENGTH));
        notification.setContent(truncate(buildContent(schedule, minutes), MAX_CONTENT_LENGTH));
        notification.setBizType("SCHEDULE");
        notification.setBizId(schedule.getId());
        notification.setReadStatus("UNREAD");
        notification.setChannels("[\"IN_APP\"]");
        notification.setCreatedAt(now);
        notificationMapper.insert(notification);
        return true;
    }

    private String buildContent(Schedule schedule, int minutes) {
        String title = nullToEmpty(schedule.getTitle());
        String startText = schedule.getStartTime().atZoneSameInstant(SHANGHAI).format(TIME_FMT);
        StringBuilder content = new StringBuilder()
                .append("「").append(title).append("」将于 ").append(startText).append(" 开始");
        if (minutes > 0) {
            content.append("（提前 ").append(minutes).append(" 分钟提醒）");
        } else {
            content.append("（已到开始时间）");
        }
        String location = StringUtils.hasText(schedule.getRoomName())
                ? schedule.getRoomName() : nullToEmpty(schedule.getLocation());
        if (StringUtils.hasText(location)) {
            content.append("，地点：").append(location.trim());
        }
        return content.toString();
    }

    /** 收件人：组织者 + 未拒绝的参会人。 */
    private List<Long> resolveRecipients(Schedule schedule) {
        Set<Long> userIds = new LinkedHashSet<>();
        if (schedule.getOrganizerId() != null && schedule.getOrganizerId() > 0) {
            userIds.add(schedule.getOrganizerId());
        }
        String json = schedule.getAttendees();
        if (StringUtils.hasText(json)) {
            try {
                JsonNode array = objectMapper.readTree(json);
                if (array != null && array.isArray()) {
                    for (JsonNode node : array) {
                        Long userId = parseLong(node.path("userId").asText(""));
                        if (userId == null || userId <= 0) {
                            continue;
                        }
                        String status = node.path("status").asText("");
                        if ("DECLINED".equalsIgnoreCase(status)) {
                            continue;
                        }
                        userIds.add(userId);
                    }
                }
            } catch (Exception e) {
                log.debug("parse schedule attendees failed, scheduleId={}", schedule.getId());
            }
        }
        return new ArrayList<>(userIds);
    }

    private List<Integer> parseReminderMinutes(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<Integer> list = objectMapper.readValue(json, new TypeReference<List<Integer>>() {
            });
            return list == null ? List.of() : list;
        } catch (Exception e) {
            log.debug("parse schedule reminder_minutes failed");
            return List.of();
        }
    }

    private Long parseLong(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
