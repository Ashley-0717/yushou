package com.yushou.api.modules.feishu.tools;

import com.yushou.api.modules.common.port.FileServicePort;
import com.yushou.api.modules.feishu.port.FeishuDocsPort;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 16.2 云文档两个工具：feishu_docs_get_content（读）、feishu_docs_upload_file（写，V1.1 网关暴露）。 */
@Component
public class FeishuDocsToolAdapter implements FeishuToolAdapter {

    private static final String GET_CONTENT = "feishu_docs_get_content";
    private static final String UPLOAD_FILE = "feishu_docs_upload_file";

    private final FeishuDocsPort docsPort;
    private final FileServicePort fileServicePort;

    public FeishuDocsToolAdapter(FeishuDocsPort docsPort, FileServicePort fileServicePort) {
        this.docsPort = docsPort;
        this.fileServicePort = fileServicePort;
    }

    @Override
    public Set<String> names() {
        return Set.of(GET_CONTENT, UPLOAD_FILE);
    }

    @Override
    public FeishuToolResult invoke(String toolName, Map<String, Object> arguments, FeishuToolContext context) {
        return GET_CONTENT.equals(toolName) ? getContent(arguments) : uploadFile(arguments, context);
    }

    private FeishuToolResult getContent(Map<String, Object> args) {
        String token = FeishuToolArgs.tokenOrUrl(args, "docToken", "docUrl");
        FeishuDocsPort.DocContent content = docsPort.getContent(token);
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (content.blocks() != null) {
            for (FeishuDocsPort.DocBlock block : content.blocks()) {
                blocks.add(FeishuToolArgs.data("type", block.type(), "text", block.text(),
                        "pageNo", block.pageNo()));
            }
        }
        return FeishuToolResult.ok(FeishuToolArgs.data("title", content.title(),
                "blocks", blocks, "revision", content.revision()));
    }

    private FeishuToolResult uploadFile(Map<String, Object> args, FeishuToolContext context) {
        String fileId = FeishuToolArgs.string(args, "fileId");
        FileServicePort.FileMeta meta = fileServicePort.findById(String.valueOf(context.tenantId()), fileId)
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND, "file not found: " + fileId));
        if (!"AVAILABLE".equals(meta.status())) {
            throw BizException.of(ErrorCode.FILE_REJECTED, "file is not available: " + fileId);
        }
        FeishuDocsPort.UploadedDoc doc = docsPort.uploadFile(new FeishuDocsPort.UploadFileCommand(
                FeishuToolArgs.string(args, "fileName"), fileId,
                FeishuToolArgs.optional(args, "folderToken"),
                FeishuToolArgs.string(args, "idempotencyKey")));
        return FeishuToolResult.ok(FeishuToolArgs.data("docToken", doc.docToken(), "url", doc.url()));
    }
}
