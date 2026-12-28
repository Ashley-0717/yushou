package com.yushou.api.document.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.support.FileContentSanitizer;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.DocumentMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** L3 敏感文档脱敏下载副本：不输出原文与原始文件，手机号/邮箱/身份证保持脱敏。 */
class DocumentFileSanitizerTest {

    private static final long TENANT_ID = 100L;
    private static final long FILE_ID = 9001L;

    @Test
    void buildMaskedOutputsMaskedTextFromParseBlocks() {
        DocumentMapper documentMapper = mock(DocumentMapper.class);
        DocAccessService docAccess = mock(DocAccessService.class);
        DocumentFileSanitizer sanitizer = new DocumentFileSanitizer(documentMapper, docAccess, new ObjectMapper());

        Document doc = new Document();
        doc.setId(123L);
        doc.setTenantId(TENANT_ID);
        doc.setFileId(FILE_ID);
        doc.setName("客户名单.xlsx");
        doc.setSensitivityLevel("L3");
        doc.setParseBlocks("[{\"blockType\":\"PARAGRAPH\",\"pageNo\":1,\"text\":\"张三 13812345678 alice@example.com\"},"
                + "{\"blockType\":\"TABLE\",\"pageNo\":2,\"table\":[[\"姓名\",\"身份证\"],[\"李四\",\"110101199001011234\"]]}]");
        when(documentMapper.selectByFileId(TENANT_ID, FILE_ID)).thenReturn(doc);

        FileObject file = new FileObject();
        file.setId(FILE_ID);
        file.setTenantId(TENANT_ID);
        file.setName("客户名单.xlsx");
        file.setBizType("DOCUMENT");

        FileContentSanitizer.SanitizedDownload masked = sanitizer.buildMasked(file);

        assertThat(masked).isNotNull();
        assertThat(masked.fileName()).isEqualTo("客户名单-脱敏.txt");
        assertThat(masked.mimeType()).startsWith("text/plain");
        String content = new String(masked.content(), StandardCharsets.UTF_8);
        assertThat(content)
                .contains("138****5678")
                .contains("a***@example.com")
                .contains("110***********1234")
                .doesNotContain("13812345678")
                .doesNotContain("alice@example.com")
                .doesNotContain("110101199001011234");
    }

    @Test
    void requiresMaskingDelegatesToDocumentAccessMaskRule() {
        DocumentMapper documentMapper = mock(DocumentMapper.class);
        DocAccessService docAccess = mock(DocAccessService.class);
        DocumentFileSanitizer sanitizer = new DocumentFileSanitizer(documentMapper, docAccess, new ObjectMapper());
        UserPrincipal user = new UserPrincipal("200", String.valueOf(TENANT_ID), "", "员工", "",
                Set.of("EMPLOYEE"), Set.of("document:read"), 1);
        FileObject file = new FileObject();
        file.setId(FILE_ID);
        file.setTenantId(TENANT_ID);
        file.setBizType("DOCUMENT");
        Document doc = new Document();
        doc.setId(123L);
        doc.setTenantId(TENANT_ID);
        doc.setFileId(FILE_ID);
        doc.setSensitivityLevel("L3");
        when(documentMapper.selectByFileId(TENANT_ID, FILE_ID)).thenReturn(doc);
        when(docAccess.requiresSensitivityMask(doc, user)).thenReturn(true);

        assertThat(sanitizer.requiresMasking(user, file)).isTrue();
        // 非文档文件不走脱敏
        FileObject audio = new FileObject();
        audio.setId(FILE_ID);
        audio.setTenantId(TENANT_ID);
        audio.setBizType("MEETING_AUDIO");
        assertThat(sanitizer.requiresMasking(user, audio)).isFalse();
    }
}
