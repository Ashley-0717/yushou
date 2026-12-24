package com.yushou.api.storage.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 文件存储与上传参数（yushou.storage.*）。
 *
 * <p>当前默认使用本地文件存储适配器（仅适合本地/单机演示）；接入 MinIO/OSS 时新增
 * {@code FileStorageService} 实现即可，Controller/Service 不感知存储介质。</p>
 */
@Component
@ConfigurationProperties(prefix = "yushou.storage")
@Getter
@Setter
public class StorageProperties {

    /** 存储适配器类型：local（默认，本地文件）/ minio（B 机 MinIO S3 API）。 */
    private String type = "local";

    /** 本地存储根目录（type=local 时使用）。 */
    private String root = "./data/files";

    /** MinIO S3 API 地址（type=minio 时使用，B 机 9000 端口，仅安全组白名单机器可访问）。 */
    private String endpoint = "http://121.196.226.27:9000";

    /** MinIO 应用 AccessKey（建议 yushou-app，仅 yushou-prod 读写删）。 */
    private String accessKey = "yushou-app";

    /** MinIO 应用 SecretKey，仅通过环境变量注入，禁止提交真实值。 */
    private String secretKey = "";

    /** MinIO region（S3 兼容协议任填，如 us-east-1）。 */
    private String region = "us-east-1";

    /** 逻辑桶名，落库到 file_object.bucket。 */
    private String bucket = "yushou-prod";

    /** 下载链接的前缀；为空时使用相对路径 /api/files。 */
    private String downloadBaseUrl = "";

    /** 本地下载链接签名密钥；生产必须通过环境变量覆盖。 */
    private String signSecret = "dev-only-storage-sign-secret-change-me";

    /** 单文件大小上限，默认 200MB（接口设计文档 2.11）。 */
    private long maxUploadBytes = 200L * 1024 * 1024;

    /** 允许上传的扩展名（小写，不含点）。 */
    private List<String> allowedExtensions = List.of(
            "doc", "docx", "pdf", "ppt", "pptx", "xls", "xlsx", "txt", "md",
            "png", "jpg", "jpeg", "webp", "m4a", "mp3", "wav"
    );

    /** 下载链接有效期（秒），接口约定 600 秒。 */
    private long downloadUrlTtlSeconds = 600;
}
