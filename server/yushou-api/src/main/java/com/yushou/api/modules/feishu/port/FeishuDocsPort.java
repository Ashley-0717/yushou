package com.yushou.api.modules.feishu.port;

import java.util.List;

/**
 * 飞书云文档端口（对应 16.2 的 feishu_docs_get_content / feishu_docs_upload_file）：
 * 12.4 文档来源提取、10.11 纪要文件归档与分发。
 */
public interface FeishuDocsPort {

    /** 读取云文档正文内容（只读）。 */
    DocContent getContent(String docToken);

    /** 上传/归档平台文件到飞书云文档；idempotencyKey 防止重复上传。 */
    UploadedDoc uploadFile(UploadFileCommand command);

    record DocContent(String title, List<DocBlock> blocks, String revision) {
    }

    record DocBlock(String type, String text, Integer pageNo) {
    }

    record UploadFileCommand(String fileName, String fileId, String folderToken, String idempotencyKey) {
    }

    record UploadedDoc(String docToken, String url) {
    }
}
