package com.yushou.api.admin;

import com.baomidou.mybatisplus.annotation.TableField;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.EvalRun;
import com.yushou.model.entity.Role;
import com.yushou.model.support.JsonbStringTypeHandler;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 回归：实体中的 PostgreSQL jsonb 列必须以 JsonbStringTypeHandler 写入，
 * 否则 MyBatis-Plus updateById/insert 会以 varchar 传参导致
 * "column xxx is of type jsonb but expression is of type character varying"（500）。
 */
class JsonbFieldMappingTest {

    private static void assertJsonb(String fieldName, Class<?> entity, String... fields) throws Exception {
        for (String name : fields) {
            Field f = entity.getDeclaredField(name);
            TableField tf = f.getAnnotation(TableField.class);
            assertThat(tf)
                    .as("%s.%s 缺少 @TableField(typeHandler = JsonbStringTypeHandler.class)", entity.getSimpleName(), name)
                    .isNotNull();
            assertThat(tf.typeHandler())
                    .as("%s.%s 的 typeHandler", entity.getSimpleName(), name)
                    .isEqualTo(JsonbStringTypeHandler.class);
        }
    }

    @Test
    void appUserJsonbColumnsUseJsonbTypeHandler() throws Exception {
        assertJsonb("app_user", AppUser.class,
                "notificationChannels", "quietHours", "defaultTemplateIds");
    }

    @Test
    void roleJsonbColumnsUseJsonbTypeHandler() throws Exception {
        assertJsonb("role", Role.class, "permissionCodes", "deptIds");
    }

    @Test
    void evalRunJsonbColumnsUseJsonbTypeHandler() throws Exception {
        assertJsonb("eval_run", EvalRun.class, "target", "metrics", "failureSamples");
    }

    /** 防御：确保上面枚举的字段名在当前实体中真实存在（防止改名后测试失效）。 */
    @Test
    void listedFieldsExist() {
        List<String> names = List.of("notificationChannels", "quietHours", "defaultTemplateIds");
        assertThat(names).allSatisfy(n -> assertThat(AppUser.class.getDeclaredFields())
                .extracting(Field::getName).contains(n));
    }
}
