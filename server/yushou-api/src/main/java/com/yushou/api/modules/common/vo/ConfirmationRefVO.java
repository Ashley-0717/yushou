package com.yushou.api.modules.common.vo;

import java.util.List;
import lombok.Data;

/**
 * 需人工确认的写操作统一 202 响应体（10.11/11.3/11.6/11.7/12.11）：
 * {confirmationId, status, expiresAt, conflicts}。接口本身不执行外部写操作，确认后才由执行器幂等执行。
 */
@Data
public class ConfirmationRefVO {
    private String confirmationId = "";
    /** 新建或不冲突的待确认项为 PENDING；11.3 复用既有确认单时返回其当前状态（PENDING/EXECUTING） */
    private String status = "PENDING";
    /** 过期时间（GMT yyyy-MM-dd HH:mm:ss） */
    private String expiresAt = "";
    /** 11.6 改期重新检测到的冲突描述，供前端即时提示；其他场景为空 */
    private List<String> conflicts = List.of();
}
