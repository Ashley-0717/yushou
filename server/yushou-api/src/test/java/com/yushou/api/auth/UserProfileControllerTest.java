package com.yushou.api.auth;

import com.yushou.api.auth.controller.UserProfileController;
import com.yushou.api.auth.dto.UserProfile;
import com.yushou.api.auth.service.UserProfileService;
import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.api.framework.web.TraceIdFilter;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 5.8 PUT /api/users/me/profile、5.9 GET /api/users/{userId}/avatar 契约测试。 */
class UserProfileControllerTest {

    private UserProfileService userProfileService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        userProfileService = mock(UserProfileService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new UserProfileController(userProfileService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter())
                .build();
    }

    private UserProfile profile() {
        return new UserProfile("1001", "林晓彤", "/api/users/1001/avatar?file=9001&expires=1&signature=abc",
                "linxiaotong@example.com", "1", "示例科技有限公司", "10", "产品部",
                List.of("EMPLOYEE"), List.of("schedule:read"), 3);
    }

    @Test
    void updateProfileReturnsUpdatedUserProfile() throws Exception {
        when(userProfileService.updateProfile(any())).thenReturn(profile());

        mockMvc.perform(put("/api/users/me/profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"林晓彤\",\"avatarFileId\":\"9001\"}"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.userId").value("1001"))
                .andExpect(jsonPath("$.data.name").value("林晓彤"))
                .andExpect(jsonPath("$.data.avatarUrl").value("/api/users/1001/avatar?file=9001&expires=1&signature=abc"))
                .andExpect(jsonPath("$.data.roles[0]").value("EMPLOYEE"));
    }

    @Test
    void updateProfileWithEmptyBodyReturnsA0401() throws Exception {
        when(userProfileService.updateProfile(any())).thenThrow(BizException.paramMissing("name or avatarFileId is required"));

        mockMvc.perform(put("/api/users/me/profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"))
                .andExpect(jsonPath("$.userTip").value("请补全必填信息后重试。"));
    }

    @Test
    void updateProfileWithInvalidNameReturnsA0402() throws Exception {
        when(userProfileService.updateProfile(any())).thenThrow(BizException.paramInvalid("name must be 1-64 characters after trim"));

        mockMvc.perform(put("/api/users/me/profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"));
    }

    @Test
    void updateProfileRequiresIdempotencyKeyAnnotation() throws Exception {
        assertThat(UserProfileController.class.getMethod("updateProfile", com.yushou.api.auth.dto.UpdateProfileRequest.class)
                .isAnnotationPresent(Idempotent.class)).isTrue();
        assertThat(UserProfileController.class.getMethod("avatar", String.class, String.class, String.class, String.class)
                .isAnnotationPresent(Idempotent.class)).isFalse();
    }

    @Test
    void avatarReturnsImageStreamWithCacheAndEtagHeaders() throws Exception {
        byte[] bytes = "PNGDATA".getBytes(StandardCharsets.UTF_8);
        when(userProfileService.resolveAvatar("1001", "9001", "1798520000", "sig"))
                .thenReturn(new UserProfileService.AvatarContent(new ByteArrayInputStream(bytes),
                        "image/png", bytes.length, "abc123"));

        mockMvc.perform(get("/api/users/1001/avatar")
                        .param("file", "9001").param("expires", "1798520000").param("signature", "sig"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG))
                .andExpect(content().bytes(bytes))
                .andExpect(header().string("Cache-Control", "private, max-age=300"))
                .andExpect(header().string("ETag", "\"abc123\""))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("inline")));
    }

    @Test
    void avatarReturnsPlain404WhenUnavailableOrSignatureInvalid() throws Exception {
        when(userProfileService.resolveAvatar("1001", "9001", "1", "bad")).thenReturn(null);

        mockMvc.perform(get("/api/users/1001/avatar")
                        .param("file", "9001").param("expires", "1").param("signature", "bad"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));
    }

    @Test
    void avatarWithMissingParamsDelegatesAndReturns404() throws Exception {
        mockMvc.perform(get("/api/users/1001/avatar"))
                .andExpect(status().isNotFound());
        org.mockito.Mockito.verify(userProfileService).resolveAvatar("1001", null, null, null);
    }
}
