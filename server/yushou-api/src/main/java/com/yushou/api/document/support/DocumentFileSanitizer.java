package com.yushou.api.document.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.support.FileContentSanitizer;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.DocumentMapper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;

/**
 * 文档敏感级下载脱敏：L3 文档（或所在可见知识库密级为 L3）被非文档所有者下载时，
 * 改为输出基于解析块的脱敏文本副本，不提供原文件。
 */
@Component
public class DocumentFileSanitizer implements FileContentSanitizer {

    private static final String NO_TEXT_TIP = "【敏感文档】当前无可导出的脱敏文本，请联系文档所有者获取纸质或线下授权。";

    private final DocumentMapper documentMapper;
    private final DocAccessService docAccess;
    private final ObjectMapper objectMapper;

    public DocumentFileSanitizer(DocumentMapper documentMapper,
                                 DocAccessService docAccess,
                                 ObjectMapper objectMapper) {
        this.documentMapper = documentMapper;
        this.docAccess = docAccess;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean requiresMasking(UserPrincipal user, FileObject file) {
        if (user == null || file == null || !"DOCUMENT".equals(file.getBizType())) {
            return false;
        }
        Document doc = findDocument(file);
        return doc != null && docAccess.requiresSensitivityMask(doc, user);
    }

    @Override
    public SanitizedDownload buildMasked(FileObject file) {
        if (file == null || !"DOCUMENT".equals(file.getBizType())) {
            return null;
        }
        Document doc = findDocument(file);
        if (doc == null) {
            return null;
        }
        String content = buildMaskedText(doc);
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        return new SanitizedDownload(maskedFileName(file.getName()), "text/plain;charset=UTF-8", bytes);
    }

    private Document findDocument(FileObject file) {
        if (file == null || file.getTenantId() == null || file.getId() == null) {
            return null;
        }
        return documentMapper.selectByFileId(file.getTenantId(), file.getId());
    }

    private String buildMaskedText(Document doc) {
        StringBuilder sb = new StringBuilder();
        sb.append("《").append(SensitivityMasker.mask(doc.getName() == null ? "" : doc.getName()))
                .append("》脱敏文本\n");
        sb.append("说明：该文档密级为 L3（敏感），共享知识库访问仅可查看脱敏后的文本内容。\n\n");
        String raw = extractText(doc.getParseBlocks());
        if (!StringUtils.hasText(raw)) {
            sb.append(NO_TEXT_TIP);
            return sb.toString();
        }
        sb.append(SensitivityMasker.mask(raw));
        return sb.toString();
    }

    /** 从解析块 JSON 提取可读文本（正文/表格）；解析失败时返回空，避免回退到原文件内容 */
    private String extractText(String parseBlocksJson) {
        if (!StringUtils.hasText(parseBlocksJson)) {
            return "";
        }
        try {
            JsonNode root = objectMapper.readTree(parseBlocksJson);
            if (root == null || !root.isArray()) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (JsonNode node : root) {
                if (node == null || node.isNull()) {
                    continue;
                }
                if (node.isTextual()) {
                    appendLine(sb, node.asText());
                    continue;
                }
                if (!node.isObject()) {
                    continue;
                }
                String text = firstText(node, "text", "content", "body");
                if (StringUtils.hasText(text)) {
                    int pageNo = firstInt(node, "pageNo", "page", "pageNumber");
                    if (pageNo > 0) {
                        sb.append("[第").append(pageNo).append("页] ");
                    }
                    appendLine(sb, text);
                }
                JsonNode table = node.get("table");
                if (table != null && table.isArray()) {
                    for (JsonNode row : table) {
                        if (row != null && row.isArray()) {
                            StringBuilder line = new StringBuilder();
                            for (JsonNode cell : row) {
                                if (line.length() > 0) {
                                    line.append(" | ");
                                }
                                line.append(cell == null || cell.isNull() ? "" : cell.asText(""));
                            }
                            appendLine(sb, line.toString());
                        }
                    }
                }
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static void appendLine(StringBuilder sb, String text) {
        if (!StringUtils.hasText(text)) {
            return;
        }
        if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
            sb.append('\n');
        }
        sb.append(text.trim()).append('\n');
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode child = node.get(field);
            if (child != null && child.isTextual() && StringUtils.hasText(child.asText())) {
                return child.asText();
            }
        }
        return null;
    }

    private static int firstInt(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode child = node.get(field);
            if (child != null && child.isNumber()) {
                return child.asInt();
            }
            if (child != null && child.isTextual()) {
                try {
                    return Integer.parseInt(child.asText().trim());
                } catch (NumberFormatException ignored) {
                    // ignore
                }
            }
        }
        return 0;
    }
}
