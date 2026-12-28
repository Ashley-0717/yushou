package com.yushou.api.modules.common.controller;

import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import com.yushou.api.modules.common.vo.DirectoryUserVO;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 人员检索（参与人选择器）：GET /api/directory/users?keyword=xxx&size=10。
 *
 * <p>仅需登录（{@link AuthContext#require()}，未登录 A0201），严格限定当前租户、仅返回 ACTIVE 用户，
 * 字段只含 userId / name / email；不复用管理员接口 {@code /api/admin/users}（需管理员权限）。</p>
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Validated
public class DirectoryController {

    private static final int MAX_KEYWORD_LENGTH = 100;
    private static final int DEFAULT_SIZE = 10;
    private static final int MAX_SIZE = 50;

    private final UserDirectoryPort userDirectoryPort;

    /** 按姓名/邮箱关键字检索当前租户在职成员（最小字段）。keyword 为空返回空列表。 */
    @GetMapping("/directory/users")
    public ApiResponse<List<DirectoryUserVO>> searchUsers(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer size) {
        UserPrincipal principal = AuthContext.require();
        String kw = keyword == null ? "" : keyword.trim();
        if (!StringUtils.hasText(kw)) {
            return ApiResponse.ok(List.of());
        }
        if (kw.length() > MAX_KEYWORD_LENGTH) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "keyword must be at most 100 characters");
        }
        int limit = size == null ? DEFAULT_SIZE : size;
        if (limit < 1 || limit > MAX_SIZE) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE, "size must be between 1 and 50");
        }
        List<DirectoryUserVO> result = new ArrayList<>();
        List<UserDirectoryPort.UserInfo> users = userDirectoryPort.search(principal.tenantId(), kw, limit);
        if (users != null) {
            for (UserDirectoryPort.UserInfo user : users) {
                if (user == null || !StringUtils.hasText(user.userId())) {
                    continue;
                }
                result.add(new DirectoryUserVO(user.userId(), user.name() == null ? "" : user.name(),
                        user.email() == null ? "" : user.email()));
                if (result.size() >= limit) {
                    break;
                }
            }
        }
        return ApiResponse.ok(result);
    }
}
