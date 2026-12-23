package com.yushou.api.config;

import com.yushou.api.framework.auth.AuthContext;
import com.yushou.common.api.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    public static class CreateRequest {
        @NotBlank(message = "名称不能为空")
        private String name;
        @Size(max = 5, message = "编码长度不能超过5")
        private String code;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }
    }

    @RestController
    @RequestMapping("/api/test")
    static class DemoController {
        @PostMapping("/valid")
        public ApiResponse<String> valid(@Valid @RequestBody CreateRequest request) {
            return ApiResponse.ok(request.getName());
        }

        @GetMapping("/type")
        public ApiResponse<Integer> type(@RequestParam int age) {
            return ApiResponse.ok(age);
        }

        @GetMapping("/illegal")
        public ApiResponse<String> illegal() {
            throw new IllegalArgumentException("bad argument");
        }

        @GetMapping("/boom")
        public ApiResponse<String> boom() {
            throw new RuntimeException("secret internal detail");
        }

        @GetMapping("/required")
        public ApiResponse<String> required() {
            AuthContext.require();
            return ApiResponse.ok("never");
        }
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new DemoController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    @Test
    void validationMissingFieldReturnsA0401() throws Exception {
        mockMvc.perform(post("/api/test/valid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"code\":\"abc\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"))
                .andExpect(jsonPath("$.errorMessage").value("name: 名称不能为空"))
                .andExpect(jsonPath("$.userTip").value("请补全必填信息后重试。"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void validationSizeConstraintReturnsA0403() throws Exception {
        mockMvc.perform(post("/api/test/valid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ok\",\"code\":\"abcdef\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"))
                .andExpect(jsonPath("$.errorMessage").value("code: 编码长度不能超过5"));
    }

    @Test
    void malformedJsonReturnsA0402() throws Exception {
        mockMvc.perform(post("/api/test/valid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void missingOrMismatchedQueryParam() throws Exception {
        mockMvc.perform(get("/api/test/type"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"))
                .andExpect(jsonPath("$.errorMessage").value("missing required parameter: age"));

        mockMvc.perform(get("/api/test/type").param("age", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"))
                .andExpect(jsonPath("$.errorMessage").value("invalid parameter type: age"));
    }

    @Test
    void illegalArgumentMapsToA0402() throws Exception {
        mockMvc.perform(get("/api/test/illegal"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"))
                .andExpect(jsonPath("$.userTip").value("提交的内容格式不正确，请检查后重试。"));
    }

    @Test
    void unexpectedExceptionReturnsB0001WithoutLeakingDetails() throws Exception {
        mockMvc.perform(get("/api/test/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("B0001"))
                .andExpect(jsonPath("$.errorMessage").value("unexpected server error"))
                .andExpect(jsonPath("$.userTip").value("系统开小差了，请稍后重试；如持续失败请联系管理员并提供追踪号。"));
    }

    @Test
    void missingAuthContextReturnsA0201() throws Exception {
        mockMvc.perform(get("/api/test/required"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0201"))
                .andExpect(jsonPath("$.userTip").value("登录已过期，请重新登录。"));
    }
}
