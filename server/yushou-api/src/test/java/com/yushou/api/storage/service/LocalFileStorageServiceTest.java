package com.yushou.api.storage.service;

import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.impl.LocalFileStorageServiceImpl;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalFileStorageServiceTest {

    @TempDir
    Path tempDir;

    private LocalFileStorageServiceImpl service;

    @BeforeEach
    void setUp() {
        StorageProperties properties = new StorageProperties();
        properties.setRoot(tempDir.toString());
        properties.setSignSecret("test-sign-secret");
        properties.setDownloadBaseUrl("https://yushou.example.com");
        service = new LocalFileStorageServiceImpl(properties);
    }

    @Test
    void putGetDeleteRoundTrip() throws Exception {
        byte[] content = "hello file".getBytes(StandardCharsets.UTF_8);
        service.put("1000/202612/1", new ByteArrayInputStream(content), content.length, "text/plain");

        try (InputStream in = service.get("1000/202612/1")) {
            assertThat(in.readAllBytes()).isEqualTo(content);
        }
        assertThat(tempDir.resolve("1000/202612/1")).exists();

        service.delete("1000/202612/1");
        assertThat(tempDir.resolve("1000/202612/1")).doesNotExist();
        assertThatThrownBy(() -> service.get("1000/202612/1"))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0420");
    }

    @Test
    void signedDownloadUrlCanBeVerifiedAndExpires() {
        String url = service.createDownloadUrl(123L, "1000/202612/123", "纪要.docx", Duration.ofSeconds(600));
        assertThat(url).startsWith("https://yushou.example.com/api/files/123/content?");
        Matcher matcher = Pattern.compile("expires=(\\d+)&signature=([0-9a-f]{64})").matcher(url);
        assertThat(matcher.find()).isTrue();
        long expires = Long.parseLong(matcher.group(1));
        String signature = matcher.group(2);

        assertThat(service.verifyDownloadUrl(123L, "1000/202612/123", expires, signature)).isTrue();
        assertThat(service.verifyDownloadUrl(123L, "1000/202612/999", expires, signature)).isFalse();
        assertThat(service.verifyDownloadUrl(123L, "1000/202612/123", expires, signature.substring(1) + "0")).isFalse();
        assertThat(service.verifyDownloadUrl(123L, "1000/202612/123", expires - 3600, signature)).isFalse();
        assertThat(service.verifyDownloadUrl(123L, "1000/202612/123", 1L, signature)).isFalse();
    }

    @Test
    void rejectsPathTraversalObjectKey() {
        assertThatThrownBy(() -> service.put("../evil.txt", new ByteArrayInputStream(new byte[]{1}), 1, "text/plain"))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0402");
        assertThatThrownBy(() -> service.put("a/../../evil.txt", new ByteArrayInputStream(new byte[]{1}), 1, "text/plain"))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0402");
    }
}
