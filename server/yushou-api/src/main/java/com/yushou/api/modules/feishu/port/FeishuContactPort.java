package com.yushou.api.modules.feishu.port;

import java.util.List;

/**
 * 飞书通讯录端口（对应 16.2 的 feishu_contact_search_user / feishu_contact_list_department_users）：
 * 10 参会人、11 参会人、12 责任人匹配与 16.1 通讯录事件处理。
 */
public interface FeishuContactPort {

    /** 按姓名/关键词搜索员工（邮箱按接口要求脱敏后返回）。 */
    List<ContactUser> searchUser(String query, String deptId);

    /** 分页查询部门成员。 */
    List<ContactUser> listDepartmentUsers(String deptId, int pageSize);

    record ContactUser(String userId, String openId, String name, String email,
                       String deptId, String deptName, String status) {
    }
}
