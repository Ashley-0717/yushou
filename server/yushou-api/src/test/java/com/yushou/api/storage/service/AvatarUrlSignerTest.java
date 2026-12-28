package com.yushou.api.storage.service;

import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.support.AvatarUrlSigner;
import org.junit.jupiter.api.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class AvatarUrlSignerTest {

    private static final Pattern URL_PATTERN =
            Pattern.compile("^(.*)/api/users/(\\d+)/avatar\\?file=(\\d+)&expires=(\\d+)&signature=([0-9a-f]{64})$");

    @Test
    void signUrlProducesVerifiableLink() {
        StorageProperties properties = new StorageProperties();
        properties.setSignSecret("unit-test-avatar-secret");
        properties.setAvatarUrlTtlSeconds(7200);
        AvatarUrlSigner signer = new AvatarUrlSigner(properties);

        String url = signer.signUrl(1001L, 9001L);

        Matcher m = URL_PATTERN.matcher(url);
        assertThat(m.matches()).isTrue();
        assertThat(m.group(1)).isEmpty();
        assertThat(m.group(2)).isEqualTo("1001");
        assertThat(m.group(3)).isEqualTo("9001");
        long expires = Long.parseLong(m.group(4));
        assertThat(expires).isGreaterThan(System.currentTimeMillis() / 1000);
        assertThat(signer.verify(1001L, 9001L, expires, m.group(5))).isTrue();
    }

    @Test
    void verifyRejectsTamperedUserFileExpiryAndExpiredLink() {
        StorageProperties properties = new StorageProperties();
        properties.setSignSecret("unit-test-avatar-secret");
        AvatarUrlSigner signer = new AvatarUrlSigner(properties);

        String url = signer.signUrl(1001L, 9001L);
        Matcher m = URL_PATTERN.matcher(url);
        assertThat(m.matches()).isTrue();
        long expires = Long.parseLong(m.group(4));
        String signature = m.group(5);

        assertThat(signer.verify(1002L, 9001L, expires, signature)).isFalse();
        assertThat(signer.verify(1001L, 9002L, expires, signature)).isFalse();
        assertThat(signer.verify(1001L, 9001L, expires + 1, signature)).isFalse();
        assertThat(signer.verify(1001L, 9001L, expires, "not-hex")).isFalse();
        assertThat(signer.verify(1001L, 9001L, expires, null)).isFalse();
        assertThat(signer.verify(1001L, 9001L, System.currentTimeMillis() / 1000 - 10,
                signature)).isFalse();
    }

    @Test
    void signUrlHonorsDownloadBaseUrl() {
        StorageProperties properties = new StorageProperties();
        properties.setSignSecret("unit-test-avatar-secret");
        properties.setDownloadBaseUrl("https://yushou.example.com/");
        AvatarUrlSigner signer = new AvatarUrlSigner(properties);

        String url = signer.signUrl(1L, 2L);
        assertThat(url).startsWith("https://yushou.example.com/api/users/1/avatar?file=2&expires=");
    }
}
