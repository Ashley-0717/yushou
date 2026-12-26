package com.yushou.api.admin.support;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminSecretCipherTest {

    private static final String KEY = "test-admin-crypto-key-0123456789";

    @Test
    void encryptRoundTripAndRandomIv() {
        AdminSecretCipher cipher = new AdminSecretCipher(KEY);
        String first = cipher.encrypt("sk-live-1234567890");
        String second = cipher.encrypt("sk-live-1234567890");

        assertThat(first).startsWith("enc:v1:").isNotEqualTo(second);
        assertThat(first).doesNotContain("sk-live");
        assertThat(cipher.decrypt(first)).isEqualTo("sk-live-1234567890");
        assertThat(cipher.decrypt(second)).isEqualTo("sk-live-1234567890");
    }

    @Test
    void decryptsLegacyBase64AndRejectsTamperedCiphertext() {
        AdminSecretCipher cipher = new AdminSecretCipher(KEY);
        String legacy = Base64.getEncoder().encodeToString("legacy-key".getBytes(StandardCharsets.UTF_8));
        assertThat(cipher.decrypt(legacy)).isEqualTo("legacy-key");

        String encrypted = cipher.encrypt("secret-value");
        String tampered = encrypted.substring(0, encrypted.length() - 2) + "AA";
        assertThat(cipher.decrypt(tampered)).isNull();
        assertThat(cipher.decrypt("")).isNull();
        assertThat(cipher.decrypt(null)).isNull();
    }

    @Test
    void rejectsMissingOrShortKey() {
        assertThatThrownBy(() -> new AdminSecretCipher(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AdminSecretCipher("   ")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AdminSecretCipher("too-short")).isInstanceOf(IllegalStateException.class);
    }
}
