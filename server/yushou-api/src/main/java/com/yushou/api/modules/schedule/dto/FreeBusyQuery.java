package com.yushou.api.modules.schedule.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 11.8 忙闲查询参数：GET /api/free_busy?userIds=a&userIds=b&startTime=...&endTime=...
 * userIds 最多 20 个，起止时间必填且跨度 ≤31 天。
 */
@Data
public class FreeBusyQuery {

    @NotEmpty
    @Size(max = 20)
    private List<@NotBlank String> userIds;

    @NotNull
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTime;

    @NotNull
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
}
