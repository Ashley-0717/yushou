package com.yushou.api.modules.feishu.adapter;

import com.yushou.api.modules.feishu.port.FeishuContactPort.ContactUser;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 6.1 通讯录真实适配器单测：搜索/部门成员请求契约、邮箱脱敏、状态归一化、deptId 过滤与参数校验。
 */
class RealFeishuContactPortTest {

    @Test
    void searchUserScansDirectoryByTenantTokenFiltersByNameAndDegradesWhenChildDeptDenied() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if ("/open-apis/contact/v3/users/find_by_department".equals(req.path())) {
                if (req.query().contains("department_id=dept_b")) {
                    return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"items\":["
                            + "{\"open_id\":\"ou_2\",\"name\":\"李四\",\"email\":\"ls@example.com\","
                            + "\"department_ids\":[\"dept_b\"],\"status\":{\"is_resigned\":true}}]}}");
                }
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"has_more\":false,\"items\":["
                        + "{\"open_id\":\"ou_1\",\"user_id\":\"u_1\",\"name\":\"张三\",\"email\":\"zhangsan@example.com\","
                        + "\"department_ids\":[\"dept_a\"],\"status\":{\"is_resigned\":false,\"is_activated\":true}},"
                        + "{\"open_id\":\"ou_2\",\"name\":\"李四\",\"email\":\"ls@example.com\","
                        + "\"department_ids\":[\"dept_b\"],\"status\":{\"is_resigned\":true}}]}}");
            }
            if (req.path().endsWith("/children")) {
                return new FeishuStubServer.Response(403, "{\"code\":99991672,\"msg\":\"Access denied\"}");
            }
            return null;
        })) {
            RealFeishuContactPort port = new RealFeishuContactPort(stub.newClient());

            List<ContactUser> all = port.searchUser("张", null);
            assertThat(all).hasSize(1);
            assertThat(all.get(0)).isEqualTo(new ContactUser("u_1", "ou_1", "张三", "zh***@example.com",
                    "dept_a", "", "ACTIVE"));
            // 子部门拉取因权限不足降级，不影响当前部门结果
            assertThat(stub.requests()).anyMatch(r -> r.path().equals(
                    "/open-apis/contact/v3/departments/0/children"));
            FeishuStubServer.Request deptRequest = stub.requests().get(0);
            assertThat(deptRequest.method()).isEqualTo("GET");
            assertThat(deptRequest.path()).isEqualTo("/open-apis/contact/v3/users/find_by_department");
            assertThat(deptRequest.query()).contains("department_id=0").contains("page_size=50")
                    .contains("user_id_type=open_id");
            assertThat(deptRequest.authorization()).isEqualTo("Bearer stub-tenant-token");

            List<ContactUser> li = port.searchUser("李", null);
            assertThat(li).extracting(ContactUser::openId).containsExactly("ou_2");
            assertThat(li.get(0).status()).isEqualTo("RESIGNED");
            assertThat(li.get(0).email()).isEqualTo("l***@example.com");

            List<ContactUser> filtered = port.searchUser("李", "dept_b");
            assertThat(filtered).extracting(ContactUser::openId).containsExactly("ou_2");
            FeishuStubServer.Request scoped = stub.lastRequest();
            assertThat(scoped.query()).contains("department_id=dept_b");
        }
    }

    @Test
    void searchUserFollowsChildDepartmentsWhenPermittedAndPaginates() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if ("/open-apis/contact/v3/users/find_by_department".equals(req.path())) {
                if (req.query().contains("department_id=od_child")) {
                    return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"items\":["
                            + "{\"open_id\":\"ou_5\",\"name\":\"王小明\",\"department_ids\":[\"od_child\"],"
                            + "\"status\":{\"is_resigned\":false,\"is_activated\":true}}]}}");
                }
                if (req.query().contains("page_token=p2")) {
                    return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"has_more\":false,\"items\":["
                            + "{\"open_id\":\"ou_3\",\"name\":\"张小明\",\"department_ids\":[\"0\"]}]}}");
                }
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"has_more\":true,\"page_token\":\"p2\","
                        + "\"items\":[{\"open_id\":\"ou_1\",\"name\":\"李一\",\"department_ids\":[\"0\"]}]}}");
            }
            if (req.path().equals("/open-apis/contact/v3/departments/0/children")) {
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"has_more\":false,\"items\":["
                        + "{\"open_department_id\":\"od_child\"}]}}");
            }
            if (req.path().equals("/open-apis/contact/v3/departments/od_child/children")) {
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"has_more\":false,\"items\":[]}}");
            }
            return null;
        })) {
            RealFeishuContactPort port = new RealFeishuContactPort(stub.newClient());

            List<ContactUser> matched = port.searchUser("小明", null);

            assertThat(matched).extracting(ContactUser::openId).containsExactly("ou_3", "ou_5");
            assertThat(stub.requests()).anyMatch(r -> r.query().contains("page_token=p2"));
        }
    }

    @Test
    void listDepartmentUsersClampsPageSizeAndParsesActivationStatus() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if ("/open-apis/contact/v3/users/find_by_department".equals(req.path())) {
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"items\":["
                        + "{\"open_id\":\"ou_9\",\"user_id\":\"u_9\",\"name\":\"王五\",\"email\":\"\","
                        + "\"department_ids\":[\"od_1\"],\"department_name\":\"产品部\","
                        + "\"status\":{\"is_resigned\":false,\"is_activated\":false}}]}}");
            }
            return null;
        })) {
            RealFeishuContactPort port = new RealFeishuContactPort(stub.newClient());

            List<ContactUser> users = port.listDepartmentUsers("od_1", 999);

            assertThat(users).hasSize(1);
            assertThat(users.get(0).deptName()).isEqualTo("产品部");
            assertThat(users.get(0).email()).isEmpty();
            assertThat(users.get(0).status()).isEqualTo("INACTIVE");
            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.query()).contains("department_id=od_1")
                    .contains("page_size=50").contains("user_id_type=open_id");
        }
    }

    @Test
    void rejectsBlankQueryOrDeptId() {
        RealFeishuContactPort port = new RealFeishuContactPort(null);

        assertThatThrownBy(() -> port.searchUser("  ", null)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> port.listDepartmentUsers("", 10)).isInstanceOf(BizException.class);
    }

    @Test
    void maskEmailHandlesEdgeCases() {
        assertThat(RealFeishuContactPort.maskEmail("ab@x.com")).isEqualTo("a***@x.com");
        assertThat(RealFeishuContactPort.maskEmail("abc@x.com")).isEqualTo("ab***@x.com");
        assertThat(RealFeishuContactPort.maskEmail("noat")).isEqualTo("n***");
        assertThat(RealFeishuContactPort.maskEmail("")).isEmpty();
    }
}
