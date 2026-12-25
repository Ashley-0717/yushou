package com.yushou.api.confirmation.service;

import com.yushou.api.confirmation.dto.ConfirmationSummaryView;
import com.yushou.api.confirmation.dto.ConfirmationView;
import com.yushou.api.confirmation.dto.DecisionRequest;
import com.yushou.common.api.PageResult;

import java.util.List;

/**
 * 第十三章 13.9 待确认列表、13.10 确认单详情、13.11 提交确认决策。
 */
public interface ConfirmationService {

    PageResult<ConfirmationSummaryView> list(List<String> statusRaw, String confirmationTypeRaw,
                                             String assigneeScopeRaw, Integer pageNum, Integer pageSize,
                                             String sortByRaw, String sortOrderRaw);

    ConfirmationView detail(String confirmationIdRaw);

    ConfirmationView decide(String confirmationIdRaw, DecisionRequest request);

    void expireOverdue(long tenantId);
}
