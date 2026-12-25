package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;

/** 15.8 eval management. */
public interface AdminEvalService {

    PageResult<AdminDtos.EvalSetVO> sets(String scene, String keyword, PageQuery query);

    AdminDtos.EvalSetVO createSet(AdminRequests.EvalSetCreateRequest request);

    AdminDtos.EvalRunCreated createRun(AdminRequests.EvalRunCreateRequest request);

    AdminDtos.EvalRunVO run(String runId);
}
