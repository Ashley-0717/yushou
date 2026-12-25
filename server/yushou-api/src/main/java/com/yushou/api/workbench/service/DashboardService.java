package com.yushou.api.workbench.service;

import com.yushou.api.workbench.dto.OverviewResponse;
import com.yushou.api.workbench.dto.SceneEntry;

import java.util.List;

/**
 * 第六章 工作台：6.1 概览、6.2 场景入口与模板推荐。
 */
public interface DashboardService {

    OverviewResponse overview(String dateParam);

    List<SceneEntry> scenes(String deptId, String role);
}
