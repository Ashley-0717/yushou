package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;

import java.util.List;

/** 15.5 prompt management. */
public interface AdminPromptService {

    PageResult<AdminDtos.PromptVO> list(String scene, String keyword, PageQuery query);

    AdminDtos.PromptVO create(AdminRequests.PromptCreateRequest request);

    List<AdminDtos.PromptVersionVO> versions(String promptId, String status);

    AdminDtos.PromptVersionVO createVersion(String promptId, AdminRequests.PromptVersionCreateRequest request);

    AdminDtos.PublicationResult publish(String promptId, String versionValue, AdminRequests.PromptPublishRequest request);
}
