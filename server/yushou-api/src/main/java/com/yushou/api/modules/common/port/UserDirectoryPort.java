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

    /**
     * 11.1 日程参与人：按原始标识批量解析平台用户（姓名 / 邮箱 / userId）。
     *
     * <p>匹配优先级：纯数字按 userId 精确查；含 {@code @} 按 email（忽略大小写）；其余按姓名
     * （英文忽略大小写、中文精确）。仅匹配同租户 {@code ACTIVE} 用户；同名多人返回 {@link MatchStatus#AMBIGUOUS}
     * 候选而不自动选第一条；未命中返回 {@link MatchStatus#NOT_FOUND}。结果按去重后的输入顺序一一对应。
     * 默认实现（开发占位）全部按未匹配返回。</p>
     */
    default List<UserMatch> resolveByTokens(String tenantId, Collection<String> tokens) {
        return List.of();
    }

    /**
     * 参与人选择器：按姓名/邮箱关键字检索当前租户 {@code ACTIVE} 用户（仅最小展示字段）。
     * 默认实现（开发占位）返回空列表。
     */
    default List<UserInfo> search(String tenantId, String keyword, int limit) {
        return List.of();
    }

    /** 参与人 token 解析结果状态。 */
    enum MatchStatus {
        /** 唯一命中一个平台用户 */
        MATCHED,
        /** 命中多个同名用户，需要用户选择或移除，不自动取第一条 */
        AMBIGUOUS,
        /** 未命中（含离职/停用/不存在） */
        NOT_FOUND
    }

    /**
     * 单个 token 的解析结果：MATCHED 时 user 非空；AMBIGUOUS 时 candidates 为同名候选；
     * NOT_FOUND 时 user 与 candidates 均为空。
     */
    record UserMatch(String token, MatchStatus status, UserInfo user, List<UserInfo> candidates) {

        public static UserMatch matched(String token, UserInfo user) {
            return new UserMatch(token, MatchStatus.MATCHED, user, List.of());
        }

        public static UserMatch ambiguous(String token, List<UserInfo> candidates) {
            return new UserMatch(token, MatchStatus.AMBIGUOUS, null,
                    candidates == null ? List.of() : List.copyOf(candidates));
        }

        public static UserMatch notFound(String token) {
            return new UserMatch(token, MatchStatus.NOT_FOUND, null, List.of());
        }
    }

    /** @param status 平台用户状态：ACTIVE / DISABLED / LEFT */
    record UserInfo(String userId, String tenantId, String name, String email, String deptId, String status) {
    }

    record UserIdentity(String userId, String tenantId, String name, String email) {
    }
}
