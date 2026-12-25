package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.modules.feishu.port.FeishuContactPort;
import com.yushou.common.exception.BizException;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 6.1 真实飞书通讯录端口：对应 16.2 的 {@code feishu_contact_search_user} /
 * {@code feishu_contact_list_department_users}，底层复用 {@link FeishuOpenApiClient}（tenant_access_token）。
 *
 * <p>接口映射（飞书开放平台）：</p>
 * <ul>
 *   <li>搜索员工：{@code GET /open-apis/search/v1/user?query=&page_size=20} → {@code data.users[]}，
 *       指定 deptId 时在返回结果中按 {@code department_ids} 过滤；</li>
 *   <li>部门成员：{@code GET /open-apis/contact/v3/users/find_by_department?department_id=&page_size=&user_id_type=open_id}
 *       → {@code data.items[]}。</li>
 * </ul>
 * <p>邮箱按 16.2 要求脱敏（保留前 1~2 位 + {@code ***} + 域名）；状态由 {@code status.is_resigned /
 * status.is_activated} 归一化为 RESIGNED / INACTIVE / ACTIVE。</p>
 */
public class RealFeishuContactPort implements FeishuContactPort {

    private static final int SEARCH_PAGE_SIZE = 20;
    private static final int MAX_DEPT_PAGE_SIZE = 50;

    private final FeishuOpenApiClient client;

    public RealFeishuContactPort(FeishuOpenApiClient client) {
        this.client = client;
    }

    @Override
    public List<ContactUser> searchUser(String query, String deptId) {
        String keyword = query == null ? "" : query.trim();
        if (!StringUtils.hasText(keyword)) {
            throw BizException.paramMissing("query is required");
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("query", keyword);
        params.put("page_size", String.valueOf(SEARCH_PAGE_SIZE));
        JsonNode data = client.get("/open-apis/search/v1/user", params).path("data");
        List<ContactUser> users = parseUsers(data.path("users"));
        if (!StringUtils.hasText(deptId)) {
            return users;
        }
        String expected = deptId.trim();
        List<ContactUser> filtered = new ArrayList<>();
        for (ContactUser user : users) {
            if (expected.equals(user.deptId())) {
                filtered.add(user);
            }
        }
        return filtered;
    }

    @Override
    public List<ContactUser> listDepartmentUsers(String deptId, int pageSize) {
        if (!StringUtils.hasText(deptId)) {
            throw BizException.paramMissing("deptId is required");
        }
        int size = Math.max(1, Math.min(pageSize <= 0 ? SEARCH_PAGE_SIZE : pageSize, MAX_DEPT_PAGE_SIZE));
        Map<String, String> params = new LinkedHashMap<>();
        params.put("department_id", deptId.trim());
        params.put("page_size", String.valueOf(size));
        params.put("user_id_type", "open_id");
        JsonNode data = client.get("/open-apis/contact/v3/users/find_by_department", params).path("data");
        return parseUsers(data.path("items"));
    }

    private List<ContactUser> parseUsers(JsonNode array) {
        List<ContactUser> result = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return result;
        }
        for (JsonNode node : array) {
            String openId = node.path("open_id").asText("");
            String userId = node.path("user_id").asText("");
            // 搜索结果仅按 open_id 索引时，userId 回退为 open_id，保证映射可用
            if (!StringUtils.hasText(userId)) {
                userId = openId;
            }
            String deptId = firstDeptId(node);
            String deptName = node.path("department_name").asText("");
            if (!StringUtils.hasText(deptName)) {
                deptName = node.path("dept_name").asText("");
            }
            result.add(new ContactUser(
                    userId,
                    openId,
                    node.path("name").asText(""),
                    maskEmail(node.path("email").asText("")),
                    deptId,
                    deptName,
                    resolveStatus(node.path("status"))));
        }
        return result;
    }

    private String firstDeptId(JsonNode node) {
        JsonNode deptIds = node.path("department_ids");
        if (deptIds.isArray() && !deptIds.isEmpty()) {
            return deptIds.get(0).asText("");
        }
        String single = node.path("department_id").asText("");
        if (StringUtils.hasText(single)) {
            return single;
        }
        JsonNode departments = node.path("departments");
        if (departments.isArray() && !departments.isEmpty()) {
            return departments.get(0).path("department_id").asText("");
        }
        return "";
    }

    private String resolveStatus(JsonNode status) {
        if (status == null || status.isMissingNode() || status.isNull()) {
            return "ACTIVE";
        }
        if (status.isTextual()) {
            return status.asText("");
        }
        if (status.path("is_resigned").asBoolean(false)) {
            return "RESIGNED";
        }
        if (status.has("is_activated") && !status.path("is_activated").asBoolean(true)) {
            return "INACTIVE";
        }
        return "ACTIVE";
    }

    /** 邮箱脱敏：{@code zhangsan@example.com → zh***@example.com}；无 {@code @} 时仅保留首位。 */
    static String maskEmail(String email) {
        if (!StringUtils.hasText(email)) {
            return "";
        }
        int at = email.indexOf('@');
        if (at < 0) {
            return email.charAt(0) + "***";
        }
        String local = email.substring(0, at);
        String domain = email.substring(at);
        if (local.length() <= 1) {
            return local + "***" + domain;
        }
        int keep = local.length() <= 2 ? 1 : 2;
        return local.substring(0, keep) + "***" + domain;
    }
}
