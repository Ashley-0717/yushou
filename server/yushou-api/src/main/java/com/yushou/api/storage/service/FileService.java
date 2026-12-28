package com.yushou.api.storage.service;

import com.yushou.api.storage.dto.DownloadUrlResponse;
import com.yushou.api.storage.dto.FileMetaResponse;
import com.yushou.model.entity.FileObject;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;

/**
 * 文件元数据与下载服务（接口设计文档 14.1~14.3）。
 */
public interface FileService {

    /** 14.1 上传文件：校验类型/大小 → SHA-256 → 存储 → 安全扫描 → 落库 file_object。 */
    FileMetaResponse upload(MultipartFile file, String bizType);

    /** 14.2 查询文件元数据。 */
    FileMetaResponse getMeta(Long fileId);

    /** 14.3 获取短时下载链接；不记录链接本身到日志。 */
    DownloadUrlResponse getDownloadUrl(Long fileId);

    /**
     * 为文件签发走后端签名下载端点（{@code GET /api/files/{fileId}/content}）的短时链接。
     * 所有存储适配器（local / minio）统一由后端流式输出，避免浏览器直接访问内网对象存储。
     */
    String createSignedDownloadUrl(FileObject file, String fileName);

    /** 供后台任务（无登录态，如语音识别拉取录音）生成可访问的下载链接，有效期至少 1 小时。 */
    String createTaskDownloadUrl(long tenantId, long fileId);

    /** 签名下载链接校验（后端内容签名/任务签名/旧本地存储签名）；通过后交给 Controller 流式输出。 */
    FileObject verifySignedAccess(Long fileId, long expires, String signature);

    InputStream openContent(FileObject file);

    /** 校验脱敏下载链接签名并生成脱敏副本内容（L3 敏感文档经由共享知识库下载时使用） */
    MaskedDownload openMaskedDownload(Long fileId, long expires, String signature);

    /** 脱敏下载副本 */
    record MaskedDownload(String fileName, String mimeType, byte[] content) {
    }

    /**
     * 5.8 更新资料时校验头像文件：存在（否则 A0420）、同租户且本人上传（否则 A0302）、
     * AVAILABLE、biz_type=AVATAR、≤2MB、MIME 为 png/jpeg/webp（否则 A0402）。
     */
    FileObject requireAvatarFile(long tenantId, long uploaderId, long fileId);

    /**
     * 5.9 读取头像对象元数据：不存在/已删除/非 AVAILABLE/非 AVATAR 返回 null。
     */
    FileObject findAvatarFile(long fileId);
}
