package com.yushou.api.workbench.mapper;

/**
 * task 完成情况统计结果。
 */
public class TaskCompletionStats {

    private Long succeeded;
    private Long total;

    public Long getSucceeded() {
        return succeeded;
    }

    public void setSucceeded(Long succeeded) {
        this.succeeded = succeeded;
    }

    public Long getTotal() {
        return total;
    }

    public void setTotal(Long total) {
        this.total = total;
    }
}
