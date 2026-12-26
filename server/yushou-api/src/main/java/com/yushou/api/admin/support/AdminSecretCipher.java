package com.yushou.api.admin.support;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 管理后台敏感字段加解密（AES-256-GCM）。
 *
 * <p>主密钥由 {@code yushou.admin.crypto-key}（环境变量 {@code ADMIN_CRYPTO_KEY}）经 SHA-256 派生，
 * 未配置或过短时启动即失败；密文格式为 {@code enc:v1:Base64(IV || ciphertext || tag)}，
 * 每次加密使用随机 12 字节 IV。历史 Base64 占位数据仅做读取兼容，新写入一律为密文。</p>
 */
@Slf4j
@Component
public class AdminSecretCipher {

    private static final String PREFIX = "enc:v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MIN_KEY_LENGTH = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    public AdminSecretCipher(@Value("${yushou.admin.crypto-key:}") String secret) {
        if (secret == null || secret.isBlank() || secret.trim().length() < MIN_KEY_LENGTH) {
            throw new IllegalStateException(
                    "yushou.admin.crypto-key（ADMIN_CRYPTO_KEY）未配置或不足 " + MIN_KEY_LENGTH
                            + " 位，无法加密模型 apiKey / 连接器凭据");
        }
        try {
            byte[] derived = MessageDigest.getInstance("SHA-256")
                    .digest(secret.getBytes(StandardCharsets.UTF_8));
            this.key = new SecretKeySpec(derived, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("failed to initialize admin secret cipher", e);
        }
    }

    /** 加密明文；null 原样返回。 */
    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new IllegalStateException("failed to encrypt sensitive field", e);
        }
    }

    /** 解密；空值或解密失败返回 null（失败仅告警，不阻断列表查询）。 */
    public String decrypt(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        if (!stored.startsWith(PREFIX)) {
            return decodeLegacy(stored);
        }
        try {
            byte[] combined = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (combined.length <= IV_BYTES) {
                throw new IllegalArgumentException("ciphertext too short");
            }
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, IV_BYTES);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] plain = cipher.doFinal(combined, IV_BYTES, combined.length - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("sensitive field decrypt failed", e);
            return null;
        }
    }

    /** 历史 Base64 占位数据只读兼容，重新保存时会写为 AES-GCM 密文。 */
    private static String decodeLegacy(String stored) {
        try {
            return new String(Base64.getDecoder().decode(stored), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            log.warn("legacy sensitive field decode failed", e);
            return null;
        }
    }
}
