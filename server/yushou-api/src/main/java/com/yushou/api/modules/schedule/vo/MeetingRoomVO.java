package com.yushou.api.modules.schedule.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 会议室可用项：{roomId, name, capacity, location, availableFlag, busy}。 */
@Data
public class MeetingRoomVO {
    private String roomId = "";
    private String name = "";
    private Integer capacity = 0;
    private String location = "";
    private Boolean availableFlag = false;
    private List<BusySlotVO> busy = new ArrayList<>();
}
