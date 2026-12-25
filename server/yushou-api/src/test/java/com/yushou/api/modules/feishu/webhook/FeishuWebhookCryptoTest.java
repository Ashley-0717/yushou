package com.yushou.api.modules.feishu.webhook;

import com.yushou.api.config.FeishuProperties;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 16.1 飞书回调加解密组件单测：验签、300 秒时间窗、AES/CBC 解密。
 */
class FeishuWebhookCryptoTest {

    private static final String ENCRYPT_KEY = "test-encrypt-key-0123456789";
    private static final String NONCE = "nonce-abc";

    private static FeishuWebhookCrypto crypto() {
        FeishuProperties props = new FeishuProperties();
        props.setEncryptKey(ENCRYPT_KEY);
        props.setVerificationToken("test-verification-token");
        return new FeishuWebhookCrypto(props);
    }

    /** 与飞书规则一致的签名：sha256(timestamp + nonce + encryptKey + rawBody) 十六进制小写。 */
    private static String sign(String timestamp, String nonce, String key, String body) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((timestamp + nonce + key + body).getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    /** 与飞书规则一致的加密（仅测试构造密文用）：key=sha256(encryptKey)，IV 前置 16 字节，Base64 输出。 */
    private static String encrypt(String key, String plaintext) throws Exception {
        byte[] keyBytes = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
        byte[] iv = new byte[16];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv));
        byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        byte[] combined = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, combined, 0, iv.length);
        System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
        return Base64.getEncoder().encodeToString(combined);
    }

    @Test
    void verifiesValidSignatureAndRejectsTamperedBodyOrWrongKey() throws Exception {
        FeishuWebhookCrypto crypto = crypto();
        String timestamp = "1766471340";
        String body = "{\"type\":\"url_verification\",\"challenge\":\"abc\"}";
        String signature = sign(timestamp, NONCE, ENCRYPT_KEY, body);

        assertThat(crypto.verifySignature(timestamp, NONCE, signature, body)).isTrue();
        assertThat(crypto.verifySignature(timestamp, NONCE, signature.toUpperCase(), body)).isTrue();
        // 篡改 body → 失败
        assertThat(crypto.verifySignature(timestamp, NONCE, signature, body + " ")).isFalse();
        // 缺少任一签名要素 → 失败
        assertThat(crypto.verifySignature(timestamp, NONCE, null, body)).isFalse();
        assertThat(crypto.verifySignature(timestamp, null, signature, body)).isFalse();
        // 密钥不一致 → 失败
        FeishuProperties other = new FeishuProperties();
        other.setEncryptKey("another-key");
        assertThat(new FeishuWebhookCrypto(other).verifySignature(timestamp, NONCE, signature, body)).isFalse();
    }

    @Test
    void encryptKeyMissingMeansUnconfiguredAndSignatureFails() {
        FeishuWebhookCrypto crypto = new FeishuWebhookCrypto(new FeishuProperties());
        assertThat(crypto.hasEncryptKey()).isFalse();
        assertThat(crypto.verifySignature("1766471340", NONCE, "deadbeef", "{}")).isFalse();
    }

    @Test
    void timestampWindowAllowsWithin300SecondsAndRejectsBeyond() {
        FeishuWebhookCrypto crypto = crypto();
        long now = 1_800_000_000L;
        assertThat(crypto.isTimestampValid(String.valueOf(now), now)).isTrue();
        assertThat(crypto.isTimestampValid(String.valueOf(now - 300), now)).isTrue();
        assertThat(crypto.isTimestampValid(String.valueOf(now + 300), now)).isTrue();
        assertThat(crypto.isTimestampValid(String.valueOf(now - 301), now)).isFalse();
        assertThat(crypto.isTimestampValid(String.valueOf(now + 301), now)).isFalse();
        assertThat(crypto.isTimestampValid("not-a-number", now)).isFalse();
        assertThat(crypto.isTimestampValid("", now)).isFalse();
        assertThat(crypto.isTimestampValid(null, now)).isFalse();
    }

    @Test
    void decryptsFeishuAesCbcEnvelope() throws Exception {
        FeishuWebhookCrypto crypto = crypto();
        String plaintext = "{\"type\":\"url_verification\",\"challenge\":\"3e8b1d\"}";
        String encrypted = encrypt(ENCRYPT_KEY, plaintext);

        assertThat(crypto.decrypt(encrypted)).isEqualTo(plaintext);
    }

    @Test
    void decryptRejectsInvalidBase64AndShortCiphertext() {
        FeishuWebhookCrypto crypto = crypto();
        assertThatThrownBy(() -> crypto.decrypt("not-base64!!")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> crypto.decrypt("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> crypto.decrypt(Base64.getEncoder().encodeToString(new byte[8])))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
