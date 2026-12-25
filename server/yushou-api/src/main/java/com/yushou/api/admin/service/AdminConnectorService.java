package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;

import java.util.List;

/** 15.6 连接器与工具（4 端点）。 */
public interface AdminConnectorService {

    List<AdminDtos.ConnectorVO> list();

    AdminDtos.ConnectorVO update(String connectorId, AdminRequests.ConnectorUpdateRequest request);

    AdminDtos.ConnectorTestResult test(String connectorId);

    List<AdminDtos.ToolVO> tools(String connectorCode, String keyword);
}
