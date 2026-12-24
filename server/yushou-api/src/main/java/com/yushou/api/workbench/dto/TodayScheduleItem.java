package com.yushou.api.workbench.dto;

public record TodayScheduleItem(
        String scheduleId,
        String title,
        String startTime,
        String endTime,
        String location,
        int participantCount,
        String source) {
}
