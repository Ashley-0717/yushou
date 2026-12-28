package com.yushou.api.auth.controller;

import com.yushou.api.auth.dto.UpdateProfileRequest;
import com.yushou.api.auth.dto.UserProfile;
import com.yushou.api.auth.service.UserProfileService;
import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 第五章 5.8 / 5.9 用户中心资料与头像接口。
 */
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserProfileController {

    private final UserProfileService userProfileService;

    /** 5.8 更新当前用户资料（PUT 写接口需 Idempotency-Key，由 @Idempotent 切面校验）。 */
    @Idempotent
    @PutMapping("/me/profile")
    public ApiResponse<UserProfile> updateProfile(@RequestBody(required = false) UpdateProfileRequest request) {
        return ApiResponse.ok(userProfileService.updateProfile(request));
    }

    /**
     * 5.9 头像读取（方案 A 签名 URL）：校验签名与当前头像后直接输出图片流；
     * 无头像、不存在或签名失效统一返回 404（不套用 ApiResponse 信封）。
     */
    @GetMapping("/{userId}/avatar")
    public ResponseEntity<InputStreamResource> avatar(@PathVariable String userId,
                                                      @RequestParam(required = false) String file,
                                                      @RequestParam(required = false) String expires,
                                                      @RequestParam(required = false) String signature) {
        UserProfileService.AvatarContent content = userProfileService.resolveAvatar(userId, file, expires, signature);
        if (content == null) {
            return ResponseEntity.notFound().build();
        }
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(content.mimeType());
        } catch (Exception e) {
            mediaType = MediaType.IMAGE_JPEG;
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(content.sizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("avatar").build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300");
        if (StringUtils.hasText(content.sha256())) {
            builder.eTag("\"" + content.sha256() + "\"");
        }
        return builder.body(new InputStreamResource(content.stream()));
    }
}
