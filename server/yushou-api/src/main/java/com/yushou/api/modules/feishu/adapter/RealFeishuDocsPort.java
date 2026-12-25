package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.modules.feishu.port.FeishuDocsPort;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 6.1 真实飞书云文档端口：对应 16.2 的 {@code feishu_docs_get_content} / {@code feishu_docs_upload_file}。
 *
 * <p>接口映射（飞书开放平台 docx / drive v1，tenant_access_token）：</p>
 * <ul>
 *   <li>读取正文：{@code GET /open-apis/docx/v1/documents/{docToken}} 取标题与 {@code revision_id}，
 *       再 {@code GET /open-apis/docx/v1/documents/{docToken}/raw_content} 取纯文本正文，按行拆为
 *       {@code paragraph} 块；</li>
 *   <li>上传归档：{@code POST /open-apis/drive/v1/files/upload_all}（multipart：file_name、parent_type=explorer、
 *       parent_node=folderToken、size、checksum、file）→ {@code data.file_token}；文件字节由
 *       {@link FeishuFileContentProvider} SPI 提供，未注册实现时快速失败 C0201；
 *       {@code idempotencyKey} 由进程内有界缓存去重（返回首次结果）。</li>
 * </ul>
 */
public class RealFeishuDocsPort implements FeishuDocsPort {

    private static final int IDEMPOTENCY_CACHE_SIZE = 256;

    private final FeishuOpenApiClient client;
    private final FeishuFileContentProvider contentProvider;
    private final Map<String, UploadedDoc> uploadedCache = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, UploadedDoc> eldest) {
            return size() > IDEMPOTENCY_CACHE_SIZE;
        }
    };

    public RealFeishuDocsPort(FeishuOpenApiClient client, FeishuFileContentProvider contentProvider) {
        this.client = client;
        this.contentProvider = contentProvider;
    }

    @Override
    public DocContent getContent(String docToken) {
        if (!StringUtils.hasText(docToken)) {
            throw BizException.paramMissing("docToken is required");
        }
        String token = docToken.trim();
        JsonNode meta = client.get("/open-apis/docx/v1/documents/" + encode(token), null).path("data")
                .path("document");
        String title = meta.path("title").asText("");
        String revision = meta.path("revision_id").asText("");
        if (!StringUtils.hasText(revision)) {
            revision = meta.path("revision").asText("");
        }
        JsonNode raw = client.get("/open-apis/docx/v1/documents/" + encode(token) + "/raw_content", null)
                .path("data");
        String content = raw.path("content").asText("");
        List<DocBlock> blocks = new ArrayList<>();
        if (StringUtils.hasText(content)) {
            for (String line : content.split("\\r?\\n")) {
                if (StringUtils.hasText(line)) {
                    blocks.add(new DocBlock("paragraph", line.trim(), null));
                }
            }
        }
        return new DocContent(title, blocks, revision);
    }

    @Override
    public UploadedDoc uploadFile(UploadFileCommand command) {
        if (command == null || !StringUtils.hasText(command.fileName()) || !StringUtils.hasText(command.fileId())) {
            throw BizException.paramMissing("fileName and fileId are required");
        }
        String key = command.idempotencyKey();
        if (StringUtils.hasText(key)) {
            synchronized (uploadedCache) {
                UploadedDoc cached = uploadedCache.get(key);
                if (cached != null) {
                    return cached;
                }
            }
        }
        if (contentProvider == null) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR,
                    "feishu docs upload requires a FeishuFileContentProvider implementation");
        }
        byte[] bytes = contentProvider.load(command.fileId());
        if (bytes == null) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu docs upload source file not found");
        }
        String folderToken = StringUtils.hasText(command.folderToken()) ? command.folderToken().trim() : "0";
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("file_name", command.fileName());
        fields.put("parent_type", "explorer");
        fields.put("parent_node", folderToken);
        fields.put("size", String.valueOf(bytes.length));
        fields.put("checksum", sha256Hex(bytes));
        JsonNode data = client.postMultipart("/open-apis/drive/v1/files/upload_all", fields, "file",
                command.fileName(), bytes).path("data");
        String docToken = data.path("file_token").asText("");
        if (!StringUtils.hasText(docToken)) {
            docToken = data.path("token").asText("");
        }
        if (!StringUtils.hasText(docToken)) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu docs upload response missing file_token");
        }
        String url = data.path("url").asText("");
        if (!StringUtils.hasText(url)) {
            url = "https://feishu.cn/file/" + docToken;
        }
        UploadedDoc uploaded = new UploadedDoc(docToken, url);
        if (StringUtils.hasText(key)) {
            synchronized (uploadedCache) {
                uploadedCache.put(key, uploaded);
            }
        }
        return uploaded;
    }

    private String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu docs checksum failed");
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
