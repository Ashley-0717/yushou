package com.yushou.api.workbench.service;

import com.yushou.api.workbench.dto.NotificationView;
import com.yushou.api.workbench.dto.ReadFlagsRequest;
import com.yushou.api.workbench.dto.ReadFlagsResponse;
import com.yushou.common.api.PageResult;

/**
 * 第六章 工作台与通知：6.3 通知列表、6.4 更新通知阅读状态。
 */
public interface MessageService {

    PageResult<NotificationView> list(String readStatus, String messageType,
                                      Integer pageNum, Integer pageSize,
                                      String sortBy, String sortOrder);

    ReadFlagsResponse markRead(ReadFlagsRequest request);
}
