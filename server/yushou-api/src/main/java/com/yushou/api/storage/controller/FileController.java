package com.yushou.api.storage.controller;

import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.api.storage.dto.DownloadUrlResponse;
import com.yushou.api.storage.dto.FileMetaResponse;
import com.yushou.model.entity.FileObject;
import com.yushou.api.storage.service.FileService;
import com.yushou.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 文件接口（接口设计文档 14.1~14.3）。
 *
 * <p>额外提供签名下载端点 {@code GET /api/files/{fileId}/content}，对应 14.3 返回的 downloadUrl；
 * 所有存储适配器（本地文件 / MinIO）统一经后端签名校验后流式输出，
 * 避免浏览器直接访问仅内网可达的 MinIO 端点。</p>
 */
@RestController
@RequestMapping("/api/files")
@RequiredArgsConstructor
public class FileController {

    private final FileService fileService;

    /** 14.1 上传文件（multipart/form-data，≤200MB）。 */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Idempotent
    public ApiResponse<FileMetaResponse> upload(
            @RequestPart(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "bizType", required = false) String bizType) {
        return ApiResponse.ok(fileService.upload(file, bizType));
    }

    /** 14.2 查询文件元数据。 */
    @GetMapping("/{fileId}")
    public ApiResponse<FileMetaResponse> meta(@PathVariable Long fileId) {
        return ApiResponse.ok(fileService.getMeta(fileId));
    }

    /** 14.3 获取短时下载链接（默认 10 分钟有效）。 */
    @GetMapping("/{fileId}/download_url")
    public ApiResponse<DownloadUrlResponse> downloadUrl(@PathVariable Long fileId) {
        return ApiResponse.ok(fileService.getDownloadUrl(fileId));
    }

    /** 14.3 签名下载入口（downloadUrl 指向这里，local / minio 统一经后端流式输出）。 */
    @GetMapping("/{fileId}/content")
    public ResponseEntity<InputStreamResource> content(@PathVariable Long fileId,
                                                       @RequestParam long expires,
                                                       @RequestParam String signature) {
        FileObject file = fileService.verifySignedAccess(fileId, expires, signature);
        InputStream in = fileService.openContent(file);
        MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
        try {
            if (file.getMimeType() != null && !file.getMimeType().isBlank()) {
                mediaType = MediaType.parseMediaType(file.getMimeType());
            }
        } catch (Exception ignored) {
            // 非法 MIME 回落为二进制流
        }
        // 下载接口固定以附件形式返回，避免 pdf/txt/md 被浏览器内联预览导致「点了没下载」
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.getName() == null ? "file" : file.getName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(file.getSizeBytes() == null ? 0L : file.getSizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(new InputStreamResource(in));
    }

    /**
     * 敏感文档脱敏下载入口：L3 文档被共享知识库内的非所有者/非管理员下载时，
     * 14.3 返回指向本端点的短时签名链接，由后端生成脱敏文本副本，原文件不外发。
     */
    @GetMapping("/{fileId}/masked_content")
    public ResponseEntity<byte[]> maskedContent(@PathVariable Long fileId,
                                                @RequestParam long expires,
                                                @RequestParam String signature) {
        FileService.MaskedDownload masked = fileService.openMaskedDownload(fileId, expires, signature);
        MediaType mediaType = MediaType.parseMediaType(
                masked.mimeType() == null || masked.mimeType().isBlank()
                        ? "text/plain;charset=UTF-8" : masked.mimeType());
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(masked.fileName() == null ? "document-脱敏.txt" : masked.fileName(),
                        StandardCharsets.UTF_8)
                .build();
        byte[] content = masked.content() == null ? new byte[0] : masked.content();
        return ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(content.length)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(content);
    }
}
