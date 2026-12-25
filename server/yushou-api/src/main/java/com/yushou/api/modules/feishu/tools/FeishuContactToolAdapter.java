package com.yushou.api.modules.feishu.tools;

import com.yushou.api.modules.feishu.port.FeishuContactPort;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 16.2 通讯录两个读工具：feishu_contact_search_user / feishu_contact_list_department_users（邮箱脱敏）。 */
@Component
public class FeishuContactToolAdapter implements FeishuToolAdapter {

    private static final String SEARCH = "feishu_contact_search_user";
    private static final String LIST_DEPT = "feishu_contact_list_department_users";

    private final FeishuContactPort contactPort;

    public FeishuContactToolAdapter(FeishuContactPort contactPort) {
        this.contactPort = contactPort;
    }

    @Override
    public Set<String> names() {
        return Set.of(SEARCH, LIST_DEPT);
    }

    @Override
    public FeishuToolResult invoke(String toolName, Map<String, Object> arguments, FeishuToolContext context) {
        List<FeishuContactPort.ContactUser> users = SEARCH.equals(toolName)
                ? contactPort.searchUser(FeishuToolArgs.string(arguments, "query"),
                        FeishuToolArgs.optional(arguments, "deptId"))
                : contactPort.listDepartmentUsers(FeishuToolArgs.string(arguments, "deptId"), pageSize(arguments));
        List<Map<String, Object>> mapped = new ArrayList<>();
        if (users != null) {
            for (FeishuContactPort.ContactUser user : users) {
                mapped.add(FeishuToolArgs.data(
                        "userId", user.userId(), "openId", user.openId(), "name", user.name(),
                        "email", FeishuToolArgs.maskEmail(user.email()),
                        "deptId", user.deptId(), "deptName", user.deptName(), "status", user.status()));
            }
        }
        return FeishuToolResult.ok(FeishuToolArgs.data("users", mapped));
    }

    private int pageSize(Map<String, Object> arguments) {
        Object value = arguments.get("pageSize");
        return value instanceof Number n ? n.intValue() : 20;
    }
}
