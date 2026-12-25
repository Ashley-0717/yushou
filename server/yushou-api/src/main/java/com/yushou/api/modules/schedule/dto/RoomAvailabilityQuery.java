package com.yushou.api.modules.schedule.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/** 11.9 会议室可用性查询参数：GET /api/meeting_rooms/availability。 */
@Data
public class RoomAvailabilityQuery {

    @NotNull
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTime;

    @NotNull
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;

    /** 最小容量（可空） */
    private Integer minCapacity;

    /** 楼宇/楼层（可空） */
    private String building;
}
