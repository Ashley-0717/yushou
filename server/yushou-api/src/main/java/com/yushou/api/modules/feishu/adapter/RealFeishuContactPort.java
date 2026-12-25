package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.modules.feishu.port.FeishuContactPort;
import com.yushou.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 6.1 真实飞书通讯录端口：对应 16.2 的 {@code feishu_contact_search_user} /
 * {@code feishu_contact_list_department_users}，底层复用 {@link FeishuOpenApiClient}（tenant_access_token）。
 *
 * <p>接口映射（飞书开放平台，应用身份）：</p>
 * <ul>
 *   <li>搜索员工：飞书 {@code GET /open-apis/search/v1/user} 仅接受 user_access_token（tenant_access_token 调用
 *       返回 99991663），应用身份无法全局搜索；改为遍历通讯录（根部门及其子部门，逐页拉取
 *       {@code find_by_department}）后按姓名关键字匹配，最多返回 20 人。递归子部门需开通
 *       {@code contact:department.organize:readonly}，未开通时自动退化为仅根部门直属成员；</li>
 *   <li>部门成员：{@code GET /open-apis/contact/v3/users/find_by_department?department_id=&page_size=&user_id_type=open_id}
 *       → {@code data.items[]}。</li>
 * </ul>
 * <p>邮箱按 16.2 要求脱敏（保留前 1~2 位 + {@code ***} + 域名）；状态由 {@code status.is_resigned /
 * status.is_activated} 归一化为 RESIGNED / INACTIVE / ACTIVE。</p>
 */
public class RealFeishuContactPort implements FeishuContactPort {

    private static final Logger log = LoggerFactory.getLogger(RealFeishuContactPort.class);

    private static final int SEARCH_PAGE_SIZE = 20;
    private static final int PAGE_SIZE = 50;
    private static final int MAX_DEPT_PAGE_SIZE = 50;
    private static final int MAX_SEARCH_DEPARTMENTS = 50;
    private static final int MAX_SEARCH_PAGES_PER_DEPT = 5;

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
        String keywordLower = keyword.toLowerCase(Locale.ROOT);
        String expected = deptId == null ? "" : deptId.trim();
        boolean singleDept = StringUtils.hasText(expected);

        List<ContactUser> matched = new ArrayList<>();
        Deque<String> pendingDepts = new ArrayDeque<>();
        Set<String> visitedDepts = new LinkedHashSet<>();
        pendingDepts.add(singleDept ? expected : "0");
        while (!pendingDepts.isEmpty() && visitedDepts.size() < MAX_SEARCH_DEPARTMENTS
                && matched.size() < SEARCH_PAGE_SIZE) {
            String dept = pendingDepts.poll();
            if (!visitedDepts.add(dept)) {
                continue;
            }
            for (ContactUser user : listDepartmentUsersPages(dept)) {
                if (matched.size() >= SEARCH_PAGE_SIZE) {
                    break;
                }
                String name = user.name() == null ? "" : user.name().toLowerCase(Locale.ROOT);
                boolean deptMatched = !singleDept || expected.equals(user.deptId());
                if (deptMatched && name.contains(keywordLower)) {
                    matched.add(user);
                }
            }
            if (!singleDept && visitedDepts.size() < MAX_SEARCH_DEPARTMENTS) {
                pendingDepts.addAll(childDepartmentIds(dept));
            }
        }
        return matched;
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

    /** 逐页拉取某部门直属成员（单部门最多 {@value #MAX_SEARCH_PAGES_PER_DEPT} 页、250 人）。 */
    private List<ContactUser> listDepartmentUsersPages(String departmentId) {
        List<ContactUser> users = new ArrayList<>();
        String pageToken = null;
        for (int page = 0; page < MAX_SEARCH_PAGES_PER_DEPT; page++) {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("department_id", departmentId);
            params.put("page_size", String.valueOf(PAGE_SIZE));
            params.put("user_id_type", "open_id");
            if (StringUtils.hasText(pageToken)) {
                params.put("page_token", pageToken);
            }
            JsonNode data = client.get("/open-apis/contact/v3/users/find_by_department", params).path("data");
            users.addAll(parseUsers(data.path("items")));
            if (!data.path("has_more").asBoolean(false)) {
                break;
            }
            pageToken = data.path("page_token").asText("");
            if (!StringUtils.hasText(pageToken)) {
                break;
            }
        }
        return users;
    }

    /** 子部门列表；未开通部门组织架构权限（99991672）等异常时降级为空，仅搜索当前部门直属成员。 */
    private List<String> childDepartmentIds(String departmentId) {
        List<String> children = new ArrayList<>();
        String pageToken = null;
        try {
            for (int page = 0; page < MAX_SEARCH_PAGES_PER_DEPT; page++) {
                Map<String, String> query = new LinkedHashMap<>();
                query.put("department_id_type", "open_department_id");
                query.put("fetch_child", "false");
                query.put("page_size", String.valueOf(PAGE_SIZE));
                if (StringUtils.hasText(pageToken)) {
                    query.put("page_token", pageToken);
                }
                JsonNode data = client.get("/open-apis/contact/v3/departments/" + departmentId
                        + "/children", query).path("data");
                JsonNode items = data.path("items");
                if (items.isArray()) {
                    for (JsonNode item : items) {
                        String id = item.path("open_department_id").asText("");
                        if (!StringUtils.hasText(id)) {
                            id = item.path("department_id").asText("");
                        }
                        if (StringUtils.hasText(id)) {
                            children.add(id);
                        }
                    }
                }
                if (!data.path("has_more").asBoolean(false)) {
                    break;
                }
                pageToken = data.path("page_token").asText("");
                if (!StringUtils.hasText(pageToken)) {
                    break;
                }
            }
        } catch (RuntimeException e) {
            log.debug("fetch child departments unavailable, fallback to current department only: dept={}, reason={}",
                    departmentId, e.getMessage());
        }
        return children;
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
