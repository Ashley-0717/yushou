package com.yushou.api.modules.feishu.adapter;

import com.yushou.api.modules.feishu.port.FeishuDocsPort.DocBlock;
import com.yushou.api.modules.feishu.port.FeishuDocsPort.DocContent;
import com.yushou.api.modules.feishu.port.FeishuDocsPort.UploadFileCommand;
import com.yushou.api.modules.feishu.port.FeishuDocsPort.UploadedDoc;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 6.1 云文档真实适配器单测：正文读取（meta + raw_content 拆段）、upload_all multipart 字段与幂等缓存、缺字节来源报错。
 */
class RealFeishuDocsPortTest {

    @Test
    void getContentReadsMetaAndSplitsRawContentIntoParagraphs() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if (req.path().equals("/open-apis/docx/v1/documents/doc_1")) {
                return FeishuStubServer.Response.ok(
                        "{\"code\":0,\"data\":{\"document\":{\"title\":\"评审纪要\",\"revision_id\":42}}}");
            }
            if (req.path().equals("/open-apis/docx/v1/documents/doc_1/raw_content")) {
                return FeishuStubServer.Response.ok(
                        "{\"code\":0,\"data\":{\"content\":\"第一段内容\\n\\n第二段内容\"}}");
            }
            return null;
        })) {
            RealFeishuDocsPort port = new RealFeishuDocsPort(stub.newClient(), null);

            DocContent content = port.getContent("doc_1");

            assertThat(content.title()).isEqualTo("评审纪要");
            assertThat(content.revision()).isEqualTo("42");
            assertThat(content.blocks()).containsExactly(
                    new DocBlock("paragraph", "第一段内容", null),
                    new DocBlock("paragraph", "第二段内容", null));
            assertThat(stub.requests()).hasSize(2);
        }
    }

    @Test
    void uploadFilePostsMultipartWithChecksumAndCachesIdempotentResult() throws Exception {
        byte[] bytes = "纪要文件内容".getBytes(StandardCharsets.UTF_8);
        java.util.zip.Adler32 adler = new java.util.zip.Adler32();
        adler.update(bytes, 0, bytes.length);
        String expectedChecksum = String.valueOf(adler.getValue());
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if (req.path().equals("/open-apis/drive/v1/files/upload_all")) {
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"file_token\":\"file_tok_1\"}}");
            }
            return null;
        })) {
            RealFeishuDocsPort port = new RealFeishuDocsPort(stub.newClient(), fileId -> bytes);

            UploadedDoc uploaded = port.uploadFile(new UploadFileCommand("纪要.txt", "platform_file_1",
                    "fld_folder_1", "up-key-1"));
            UploadedDoc again = port.uploadFile(new UploadFileCommand("纪要.txt", "platform_file_1",
                    "fld_folder_1", "up-key-1"));

            assertThat(uploaded.docToken()).isEqualTo("file_tok_1");
            assertThat(uploaded.url()).isEqualTo("https://feishu.cn/file/file_tok_1");
            assertThat(again).isEqualTo(uploaded);
            assertThat(stub.requests()).hasSize(1);
            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.body())
                    .contains("name=\"file_name\"")
                    .contains("纪要.txt")
                    .contains("name=\"parent_type\"")
                    .contains("explorer")
                    .contains("name=\"parent_node\"")
                    .contains("fld_folder_1")
                    .contains("name=\"size\"")
                    .contains(String.valueOf(bytes.length))
                    .contains("name=\"checksum\"")
                    .contains(expectedChecksum)
                    .contains("name=\"file\"; filename=\"纪要.txt\"")
                    .contains("纪要文件内容");
        }
    }

    @Test
    void uploadFailsFastWithoutContentProviderOrSourceFile() {
        RealFeishuDocsPort noProvider = new RealFeishuDocsPort(null, null);
        assertThatThrownBy(() -> noProvider.uploadFile(new UploadFileCommand("a.txt", "f1", null, "k")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());

        RealFeishuDocsPort missingFile = new RealFeishuDocsPort(null, fileId -> null);
        assertThatThrownBy(() -> missingFile.uploadFile(new UploadFileCommand("a.txt", "f1", null, "k")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());
        assertThatThrownBy(() -> missingFile.getContent(" "))
                .isInstanceOf(BizException.class);
    }
}
