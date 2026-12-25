package com.yushou.api.modules.schedule.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 11.9 会议室可用性响应：{sourceStatus, rooms}。
 * V1.0 未接入会议室数据源时默认 sourceStatus=UNAVAILABLE、rooms=[]（前端隐藏选择但不阻塞创建日程）。
 */
@Data
public class RoomAvailabilityVO {
    /** OK / UNAVAILABLE */
    private String sourceStatus = "UNAVAILABLE";
    private List<MeetingRoomVO> rooms = new ArrayList<>();
}
