package com.yushou.api.modules.schedule.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 11.8 忙闲查询响应：{timeZone:"GMT", users:[...]}。失败用户 busy=[] 并标记 queryStatus。 */
@Data
public class FreeBusyVO {
    private String timeZone = "GMT";
    private List<FreeBusyUserVO> users = new ArrayList<>();
}
