package com.yushou.api.modules.common.port;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 用户/组织目录（B1）端口：参会人/责任人校验、姓名邮箱展示、16.1 飞书身份映射。
 *
 * <p>B1 未交付真实实现前由开发占位实现返回空结果（不虚构用户）。</p>
 */
public interface UserDirectoryPort {

    Optional<UserInfo> findById(String tenantId, String userId);

    List<UserInfo> findByIds(String tenantId, Collection<String> userIds);

    /**
     * 按飞书身份反查平台用户与租户：先按 openId，再按飞书 user_id。
     *
     * @param openId       飞书 open_id（ou_xxx），可为空
     * @param feishuUserId 飞书 user_id（u_xxx），可为空
     */
    Optional<UserIdentity> findByFeishuIdentity(String openId, String feishuUserId);

    /** @param status 平台用户状态：ACTIVE / DISABLED / LEFT */
    record UserInfo(String userId, String tenantId, String name, String email, String deptId, String status) {
    }

    record UserIdentity(String userId, String tenantId, String name, String email) {
    }
}
