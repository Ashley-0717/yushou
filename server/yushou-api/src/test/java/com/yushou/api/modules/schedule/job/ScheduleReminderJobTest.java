package com.yushou.api.modules.schedule.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.mapper.NotificationMapper;
import com.yushou.mapper.ScheduleMapper;
import com.yushou.mapper.ScheduleReminderLogMapper;
import com.yushou.model.entity.Notification;
import com.yushou.model.entity.Schedule;
import com.yushou.model.entity.ScheduleReminderLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduleReminderJobTest {

    private static final long TENANT_ID = 100L;
    private static final long SCHEDULE_ID = 200L;
    private static final long ORGANIZER_ID = 301L;
    private static final long ATTENDEE_ID = 302L;
    private static final long DECLINED_ID = 303L;
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 28, 6, 0, 0, 0, ZoneOffset.UTC);

    private ScheduleMapper scheduleMapper;
    private ScheduleReminderLogMapper reminderLogMapper;
    private NotificationMapper notificationMapper;
    private ScheduleReminderJob job;

    @BeforeEach
    void setUp() {
        scheduleMapper = mock(ScheduleMapper.class);
        reminderLogMapper = mock(ScheduleReminderLogMapper.class);
        notificationMapper = mock(NotificationMapper.class);
        job = new ScheduleReminderJob(scheduleMapper, reminderLogMapper, notificationMapper, new ObjectMapper());
        when(reminderLogMapper.insertIgnore(any(ScheduleReminderLog.class))).thenReturn(1);
    }

    private Schedule schedule(OffsetDateTime start, String reminderJson) {
        Schedule s = new Schedule();
        s.setId(SCHEDULE_ID);
        s.setTenantId(TENANT_ID);
        s.setOrganizerId(ORGANIZER_ID);
        s.setTitle("产品评审会");
        s.setLocation("会议室A");
        s.setStartTime(start);
        s.setEndTime(start.plusHours(1));
        s.setStatus("ACTIVE");
        s.setReminderMinutes(reminderJson);
        s.setAttendees("""
                [{"userId":"302","name":"陈默","status":"INVITED"},
                 {"userId":"303","name":"李四","status":"DECLINED"}]
                """);
        return s;
    }

    @Test
    void scan_sendsReminderToOrganizerAndActiveAttendeesOnly() {
        when(scheduleMapper.selectForReminder(eq(NOW), any(OffsetDateTime.class)))
                .thenReturn(List.of(schedule(NOW.plusMinutes(20), "[20]")));

        job.scan(NOW);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper, times(2)).insert(captor.capture());
        List<Notification> sent = captor.getAllValues();
        assertThat(sent).extracting(Notification::getUserId).containsExactlyInAnyOrder(ORGANIZER_ID, ATTENDEE_ID);
        assertThat(sent).allSatisfy(n -> {
            assertThat(n.getMessageType()).isEqualTo("REMINDER");
            assertThat(n.getBizType()).isEqualTo("SCHEDULE");
            assertThat(n.getBizId()).isEqualTo(SCHEDULE_ID);
            assertThat(n.getTitle()).isEqualTo("日程提醒：产品评审会");
            assertThat(n.getContent()).contains("提前 20 分钟提醒").contains("会议室A");
            assertThat(n.getReadStatus()).isEqualTo("UNREAD");
        });
        verify(reminderLogMapper, times(2)).insertIgnore(any(ScheduleReminderLog.class));
    }

    @Test
    void scan_skipsWhenNotDueOrAlreadySent() {
        // 距开始还有 30 分钟，提前 20 分钟的提醒尚未到点
        when(scheduleMapper.selectForReminder(eq(NOW), any(OffsetDateTime.class)))
                .thenReturn(List.of(schedule(NOW.plusMinutes(30), "[20]")));
        job.scan(NOW);
        verify(notificationMapper, never()).insert(any(Notification.class));

        // 已提醒过（唯一键冲突返回 0）不重复写入
        when(reminderLogMapper.insertIgnore(any(ScheduleReminderLog.class))).thenReturn(0);
        when(scheduleMapper.selectForReminder(eq(NOW), any(OffsetDateTime.class)))
                .thenReturn(List.of(schedule(NOW.plusMinutes(20), "[20]")));
        job.scan(NOW);
        verify(notificationMapper, never()).insert(any(Notification.class));
    }

    @Test
    void scan_skipsExpiredReminderAndInvalidEntries() {
        // 日程已开始且提醒时刻早于宽限窗口（如服务停机），不事后补发
        when(scheduleMapper.selectForReminder(eq(NOW), any(OffsetDateTime.class)))
                .thenReturn(List.of(schedule(NOW.minusMinutes(10), "[20]")));
        job.scan(NOW);
        verify(notificationMapper, never()).insert(any(Notification.class));

        // 空提醒配置不发送
        when(scheduleMapper.selectForReminder(eq(NOW), any(OffsetDateTime.class)))
                .thenReturn(List.of(schedule(NOW.plusMinutes(10), "[]")));
        job.scan(NOW);
        verify(notificationMapper, never()).insert(any(Notification.class));
        verify(reminderLogMapper, never()).insertIgnore(any(ScheduleReminderLog.class));
    }

    @Test
    void scan_emptySchedulesDoesNothing() {
        when(scheduleMapper.selectForReminder(eq(NOW), any(OffsetDateTime.class))).thenReturn(List.of());
        job.scan(NOW);
        verify(notificationMapper, never()).insert(any(Notification.class));
    }
}
