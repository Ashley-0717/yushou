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
    void searchUserCallsSearchApiFiltersByDeptAndMasksEmail() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if ("/open-apis/search/v1/user".equals(req.path())) {
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"users\":["
                        + "{\"open_id\":\"ou_1\",\"user_id\":\"u_1\",\"name\":\"张三\",\"email\":\"zhangsan@example.com\","
                        + "\"department_ids\":[\"dept_a\"],\"status\":{\"is_resigned\":false,\"is_activated\":true}},"
                        + "{\"open_id\":\"ou_2\",\"name\":\"李四\",\"email\":\"ls@example.com\","
                        + "\"department_ids\":[\"dept_b\"],\"status\":{\"is_resigned\":true}}]}}");
            }
            return null;
        })) {
            RealFeishuContactPort port = new RealFeishuContactPort(stub.newClient());

            List<ContactUser> all = port.searchUser("张", null);
            assertThat(all).hasSize(2);
            assertThat(all.get(0)).isEqualTo(new ContactUser("u_1", "ou_1", "张三", "zh***@example.com",
                    "dept_a", "", "ACTIVE"));
            assertThat(all.get(1)).isEqualTo(new ContactUser("ou_2", "ou_2", "李四", "l***@example.com",
                    "dept_b", "", "RESIGNED"));

            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.query()).contains("query=%E5%BC%A0").contains("page_size=20");
            assertThat(request.authorization()).isEqualTo("Bearer stub-tenant-token");

            List<ContactUser> filtered = port.searchUser("张", "dept_b");
            assertThat(filtered).extracting(ContactUser::openId).containsExactly("ou_2");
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
