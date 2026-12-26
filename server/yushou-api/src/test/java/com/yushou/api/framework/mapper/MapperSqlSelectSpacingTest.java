package com.yushou.api.framework.mapper;

import com.yushou.mapper.MeetingMinuteVersionMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 防回归：Mapper 注解 SQL 拼接时必须保证关键字后有空白。
 *
 * <p>背景（YS-QA-ISSUE-20261226-01）：若在 Java 文本块把 {@code SELECT } 与结束定界符写在同一行，
 * 文本块会裁掉行尾空格，运行时 SQL 变成 {@code SELECTid, tenant_id, ...}，PG 报语法错误，
 * 接口返回 500 B0001。10.10 纪要版本列表曾因此失败，故加两类检查：
 * ① 用 MyBatis 真实解析 selectPage 的动态 SQL，断言关键字与列名之间有空白；
 * ② 静态扫描 com.yushou.mapper 下全部注解 SQL，禁止 {@code SELECT} 直接紧跟标识符字符。</p>
 */
class MapperSqlSelectSpacingTest {

    /** 关键字直接粘连后续标识符（如 SELECTid）或数字（SELECT1）的坏写法。 */
    private static final Pattern GLUED_SELECT = Pattern.compile("\\bSELECT[A-Za-z0-9_]");

    @Test
    void meetingMinuteVersionSelectPageMustRenderKeywordWhitespace() {
        Configuration configuration = new Configuration();
        configuration.addMapper(MeetingMinuteVersionMapper.class);

        MappedStatement statement = configuration.getMappedStatement(
                MeetingMinuteVersionMapper.class.getName() + ".selectPage");

        String descSql = render(statement, false);
        String ascSql = render(statement, true);

        for (String sql : new String[]{descSql, ascSql}) {
            assertThat(sql)
                    .as("selectPage 渲染出的 SQL 必须有 SELECT 与列名之间的空白")
                    .doesNotContain("SELECTid")
                    .containsPattern("(?is)\\bSELECT\\s+id\\s*,")
                    .contains("FROM meeting_minute_version");
        }
        assertThat(descSql).containsPattern("(?is)ORDER BY\\s+version\\s+DESC");
        assertThat(ascSql).containsPattern("(?is)ORDER BY\\s+version\\s+ASC");
    }

    @Test
    void allMapperAnnotationSqlMustNotGlueSelectKeyword() throws Exception {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources("classpath*:com/yushou/mapper/*.class");
        assertThat(resources).as("应能扫描到 Mapper 字节码").isNotEmpty();

        int checkedStatements = 0;
        for (Resource resource : resources) {
            String filename = resource.getFilename();
            if (filename == null || filename.contains("$")) {
                continue;
            }
            String className = "com.yushou.mapper." + filename.substring(0, filename.length() - ".class".length());
            Class<?> mapperClass = Class.forName(className);
            if (!mapperClass.isInterface()) {
                continue;
            }
            for (Method method : mapperClass.getDeclaredMethods()) {
                for (String sql : annotationSql(method)) {
                    checkedStatements++;
                    assertThat(GLUED_SELECT.matcher(sql).find())
                            .as("%s#%s 注解 SQL 中 SELECT 后缺少空白：%s", className, method.getName(), sql)
                            .isFalse();
                }
            }
        }
        assertThat(checkedStatements).as("扫描到的注解 SQL 数量").isGreaterThan(50);
    }

    private static String render(MappedStatement statement, boolean asc) {
        Map<String, Object> params = new HashMap<>();
        params.put("tenantId", 1L);
        params.put("meetingId", 2L);
        params.put("asc", asc);
        params.put("limit", 10);
        params.put("offset", 0L);
        BoundSql boundSql = statement.getBoundSql(params);
        return boundSql.getSql();
    }

    private static String[] annotationSql(Method method) {
        Select select = method.getAnnotation(Select.class);
        if (select != null) {
            return select.value();
        }
        Insert insert = method.getAnnotation(Insert.class);
        if (insert != null) {
            return insert.value();
        }
        Update update = method.getAnnotation(Update.class);
        if (update != null) {
            return update.value();
        }
        Delete delete = method.getAnnotation(Delete.class);
        if (delete != null) {
            return delete.value();
        }
        return new String[0];
    }
}
