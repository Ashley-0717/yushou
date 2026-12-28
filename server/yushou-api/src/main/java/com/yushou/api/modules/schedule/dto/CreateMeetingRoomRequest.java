package com.yushou.api.modules.schedule.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 新增会议位置请求体：POST /api/meeting_rooms。 */
@Data
public class CreateMeetingRoomRequest {

    /** 会议位置名称，≤100 字，租户内唯一 */
    @NotBlank
    @Size(max = 100)
    private String name;
}
