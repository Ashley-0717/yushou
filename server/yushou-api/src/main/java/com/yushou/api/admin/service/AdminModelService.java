package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;

import java.util.List;

/** 15.4 model and route. */
public interface AdminModelService {

    List<AdminDtos.ModelVO> list(String capability, Boolean enabled);

    AdminDtos.ModelVO create(AdminRequests.ModelUpsertRequest request);

    AdminDtos.ModelVO update(String modelId, AdminRequests.ModelUpsertRequest request);

    AdminDtos.ModelTestResult test(String modelId, AdminRequests.ModelTestRequest request);

    List<AdminDtos.ModelRouteVO> routes();

    AdminDtos.ModelRouteVO updateRoute(String scene, AdminRequests.ModelRouteUpdateRequest request);
}
