package com.yushou.api.auth.service;

import com.yushou.api.auth.dto.UpdateProfileRequest;
import com.yushou.api.auth.dto.UserProfile;

import java.io.InputStream;

/**
 * 第五章 5.8 / 5.9：当前用户资料（昵称、头像）更新与头像读取。
 */
public interface UserProfileService {

    /** 5.8 更新当前用户资料（presence 语义）：返回更新后的 UserProfile（avatarUrl 为签名地址）。 */
    UserProfile updateProfile(UpdateProfileRequest request);

    /**
     * 5.9 校验签名并读取头像图片流；无头像、不存在、非当前头像或签名失效统一返回 null（由 Controller 输出 404）。
     */
    AvatarContent resolveAvatar(String userId, String fileId, String expires, String signature);

    /** 头像图片内容（Controller 直接流式输出）。 */
    record AvatarContent(InputStream stream, String mimeType, long sizeBytes, String sha256) {
    }
}
