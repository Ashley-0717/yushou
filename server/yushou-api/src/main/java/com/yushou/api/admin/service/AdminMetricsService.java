package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;

/** 15.9 operations overview. */
public interface AdminMetricsService {

    AdminDtos.MetricsOverviewVO overview(String period, String deptId);
}
