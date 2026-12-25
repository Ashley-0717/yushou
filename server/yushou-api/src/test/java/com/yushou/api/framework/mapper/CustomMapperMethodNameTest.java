package com.yushou.api.framework.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.mapper.WorkItemMapper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 防回归：自定义 @Select/@Insert 等注解方法不能与 MyBatis-Plus BaseMapper 方法同名。
 *
 * <p>MyBatis 的 MappedStatement id 只按「接口全限定名 + 方法名」计算，不区分参数。
 * 一旦自定义方法（如 12.1 列表的 13 参数版本）与 BaseMapper.selectList(Wrapper) 撞名，
 * 就会抢占 MP 注入的 MappedStatement，导致 6.1 工作台概览等调用 BaseMapper 版本的地方
 * 参数绑定失败并抛 500 B0001。第十二章曾因此造成线上回归，故加此静态检查。</p>
 *
 * <p>其他 mapper（ConversationMapper / ConversationMessageMapper / KnowledgeBaseAclMapper /
 * TaskStepMapper）存在历史同名方法，属另案整改，不在本用例范围内。</p>
 */
class CustomMapperMethodNameTest {

    @Test
    void workItemMapperCustomMethodsMustNotShadowBaseMapper() {
        Set<String> baseMethodNames = Arrays.stream(BaseMapper.class.getMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());

        Set<String> clashes = Arrays.stream(WorkItemMapper.class.getDeclaredMethods())
                .map(Method::getName)
                .filter(baseMethodNames::contains)
                .collect(Collectors.toSet());

        assertThat(clashes)
                .as("自定义 mapper 方法名与 BaseMapper 撞名会导致 MappedStatement 覆盖")
                .isEmpty();
    }
}
