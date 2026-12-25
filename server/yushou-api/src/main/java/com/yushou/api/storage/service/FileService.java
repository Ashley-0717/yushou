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

    /** 本地存储适配器的签名链接校验；通过后交给 Controller 流式输出。 */
    FileObject verifySignedAccess(Long fileId, long expires, String signature);

    InputStream openContent(FileObject file);
}
