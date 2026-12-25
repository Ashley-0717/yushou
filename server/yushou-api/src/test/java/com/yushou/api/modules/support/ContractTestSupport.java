package com.yushou.api.modules.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.config.JacksonConfig;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 契约测试基座：standalone MockMvc + 与生产一致的 Jackson 配置（UTC yyyy-MM-dd HH:mm:ss、忽略未知字段）
 * 与全局异常处理（统一响应信封 / 参数校验错误码映射）。
 */
public final class ContractTestSupport {

    private ContractTestSupport() {
    }

    /** 使用 JacksonConfig 同一套 customizer 构造 ObjectMapper，避免测试与线上时间格式不一致。 */
    public static ObjectMapper objectMapper() {
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        new JacksonConfig().yushouJacksonCustomizer().customize(builder);
        return builder.build();
    }

    /** 构建只含指定 Controller 的 MockMvc（不加载 Security/AOP，专注参数绑定与统一信封契约）。 */
    public static MockMvc mockMvc(Object... controllers) {
        MappingJackson2HttpMessageConverter converter =
                new MappingJackson2HttpMessageConverter(objectMapper());
        return MockMvcBuilders.standaloneSetup(controllers)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(converter)
                .build();
    }
}
