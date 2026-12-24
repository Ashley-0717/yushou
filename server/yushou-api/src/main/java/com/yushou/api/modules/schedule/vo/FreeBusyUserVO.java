package com.yushou.api.modules.schedule.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 单个用户的忙闲结果：{userId, userName, queryStatus, busy}；queryStatus ∈ OK/NO_PERMISSION/FAILED。 */
@Data
public class FreeBusyUserVO {
    private String userId = "";
    private String userName = "";
    private String queryStatus = "OK";
    private List<BusySlotVO> busy = new ArrayList<>();
}
