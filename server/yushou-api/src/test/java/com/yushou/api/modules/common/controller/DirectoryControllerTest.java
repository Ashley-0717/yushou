package com.yushou.api.modules.common.controller;

import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.UserDirectoryPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 人员检索接口（参与人选择器）：登录校验、租户限定（由端口按当前主体 tenantId 调用）、
 * 最小字段输出、关键字为空与参数越界校验。
 */
class DirectoryControllerTest {

    private static final String TENANT = "1938471029384750000";
    private static final String USER = "1938471029384751001";

    private UserDirectoryPort userDirectoryPort;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        userDirectoryPort = mock(UserDirectoryPort.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new DirectoryController(userDirectoryPort))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        AuthContext.set(new UserPrincipal(USER, TENANT, "d-1", "张三", "zhangsan@example.com",
                Set.of("EMPLOYEE"), Set.of("schedule:read"), 1));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    @Test
    void searchUsersReturnsMinimalFieldsForCurrentTenant() throws Exception {
        when(userDirectoryPort.search(eq(TENANT), eq("li"), eq(10)))
                .thenReturn(List.of(
                        new UserDirectoryPort.UserInfo("2001", TENANT, "李四", "lisi@example.com", "d-2", "ACTIVE"),
                        new UserDirectoryPort.UserInfo("2002", TENANT, "Linda", "linda@example.com", "d-2", "ACTIVE")));

        mockMvc.perform(get("/api/directory/users").param("keyword", " li "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].userId").value("2001"))
                .andExpect(jsonPath("$.data[0].name").value("李四"))
                .andExpect(jsonPath("$.data[0].email").value("lisi@example.com"))
                .andExpect(jsonPath("$.data[0].status").doesNotExist())
                .andExpect(jsonPath("$.data[0].deptId").doesNotExist());
    }

    @Test
    void searchUsersBlankKeywordReturnsEmptyWithoutQuerying() throws Exception {
        mockMvc.perform(get("/api/directory/users").param("keyword", "   "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        verify(userDirectoryPort, never()).search(anyString(), anyString(), anyInt());
    }

    @Test
    void searchUsersRejectsOutOfRangeSize() throws Exception {
        mockMvc.perform(get("/api/directory/users").param("keyword", "li").param("size", "51"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0403"));
        verify(userDirectoryPort, never()).search(anyString(), anyString(), anyInt());
    }

    @Test
    void searchUsersRequiresLogin() throws Exception {
        AuthContext.clear();
        mockMvc.perform(get("/api/directory/users").param("keyword", "li"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0201"));
        verify(userDirectoryPort, never()).search(anyString(), anyString(), anyInt());
    }
}
