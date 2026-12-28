package com.yushou.api.auth.dto;

/**
 * 5.8 更新当前用户资料请求体（presence 语义：未出现字段不修改）。
 *
 * <p>{@code name} 出现时必须为合法昵称；{@code avatarFileId} 出现时，
 * {@code null}/空串表示清空头像，非空表示绑定本人已上传的 AVATAR 文件。</p>
 */
public class UpdateProfileRequest {

    private String name;
    private boolean namePresent;
    private String avatarFileId;
    private boolean avatarFileIdPresent;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
        this.namePresent = true;
    }

    public boolean isNamePresent() {
        return namePresent;
    }

    public String getAvatarFileId() {
        return avatarFileId;
    }

    public void setAvatarFileId(String avatarFileId) {
        this.avatarFileId = avatarFileId;
        this.avatarFileIdPresent = true;
    }

    public boolean isAvatarFileIdPresent() {
        return avatarFileIdPresent;
    }
}
