package com.yushou.api.modules.feishu.webhook;

import com.yushou.api.config.FeishuProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 16.1 飞书回调验签与 AES 解密（对应接口设计文档 2.12 / 16.1、任务清单 WP4 4.1）。
 *
 * <ul>
 *   <li>验签：{@code sha256(timestamp + nonce + encryptKey + rawBody)} 十六进制小写，与
 *       {@code X-Lark-Signature} 做常量时间比较（事件订阅/卡片回调统一按飞书规则，密钥取 encryptKey）。</li>
 *   <li>时间窗口：{@code X-Lark-Request-Timestamp}（秒）与服务端偏差超过 300 秒拒绝，防重放。</li>
 *   <li>解密：AES/CBC/PKCS5Padding，密钥为 {@code sha256(encryptKey)} 原始 32 字节摘要，
 *       密文 Base64 解码后前 16 字节为 IV、其余为密文，对应请求体 {@code {"encrypt":"..."}}。</li>
 * </ul>
 *
 * <p>密钥只从 {@link FeishuProperties}（环境变量注入）读取，不落代码、不打印日志。</p>
 */
@Component
public class FeishuWebhookCrypto {

    /** 时间戳允许的最大偏差（秒），文档 2.12 / 16.1 规定 300 秒。 */
    public static final long MAX_TIMESTAMP_SKEW_SECONDS = 300;

    private static final String SIGN_ALGORITHM = "SHA-256";
    private static final String CIPHER_TRANSFORMATION = "AES/CBC/PKCS5Padding";
    private static final int IV_LENGTH_BYTES = 16;

    private final FeishuProperties properties;

    public FeishuWebhookCrypto(FeishuProperties properties) {
        this.properties = properties;
    }

    /** 是否已配置签名/解密所需的 Encrypt Key（未配置时回调入口应拒绝并提示运维补齐环境变量）。 */
    public boolean hasEncryptKey() {
        return StringUtils.hasText(properties.getEncryptKey());
    }

    /**
     * 校验时间戳格式与 300 秒窗口。
     *
     * @param timestampHeader {@code X-Lark-Request-Timestamp}，Unix 秒（可为毫秒串的长度不做兼容，按飞书规范为秒）
     * @param nowEpochSeconds 服务端当前 Unix 秒
     * @return true=格式合法且在 ±300 秒内
     */
    public boolean isTimestampValid(String timestampHeader, long nowEpochSeconds) {
        if (!StringUtils.hasText(timestampHeader)) {
            return false;
        }
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampHeader.trim());
        } catch (NumberFormatException e) {
            return false;
        }
        return Math.abs(nowEpochSeconds - timestamp) <= MAX_TIMESTAMP_SKEW_SECONDS;
    }

    /**
     * 按飞书规则校验 {@code X-Lark-Signature}：sha256(timestamp + nonce + encryptKey + rawBody)。
     *
     * @param timestampHeader 请求头 X-Lark-Request-Timestamp
     * @param nonceHeader     请求头 X-Lark-Request-Nonce
     * @param signatureHeader 请求头 X-Lark-Signature（十六进制）
     * @param rawBody         原始请求体（必须与参与签名的字节一致，解密前）
     * @return true=签名匹配
     */
    public boolean verifySignature(String timestampHeader, String nonceHeader,
                                   String signatureHeader, String rawBody) {
        String encryptKey = properties.getEncryptKey();
        if (!StringUtils.hasText(encryptKey)
                || !StringUtils.hasText(timestampHeader)
                || !StringUtils.hasText(nonceHeader)
                || !StringUtils.hasText(signatureHeader)) {
            return false;
        }
        String content = timestampHeader.trim() + nonceHeader.trim() + encryptKey
                + (rawBody == null ? "" : rawBody);
        byte[] expected = sha256Hex(content).getBytes(StandardCharsets.UTF_8);
        byte[] provided = signatureHeader.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, provided);
    }

    /**
     * 解密飞书加密事件体中的 Base64 密文。
     *
     * @param encryptBase64 {@code {"encrypt":"..."}} 的 encrypt 字段值
     * @return 解密后的 JSON 明文（UTF-8）
     * @throws IllegalArgumentException 密文为空/无法解码/长度不足
     * @throws GeneralSecurityException AES 解密失败（密钥不匹配或密文损坏）
     */
    public String decrypt(String encryptBase64) throws GeneralSecurityException {
        String encryptKey = properties.getEncryptKey();
        if (!StringUtils.hasText(encryptKey)) {
            throw new IllegalArgumentException("feishu encrypt key is not configured");
        }
        if (!StringUtils.hasText(encryptBase64)) {
            throw new IllegalArgumentException("encrypt payload is empty");
        }
        byte[] encrypted;
        try {
            encrypted = Base64.getDecoder().decode(encryptBase64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("encrypt payload is not valid base64", e);
        }
        if (encrypted.length <= IV_LENGTH_BYTES) {
            throw new IllegalArgumentException("encrypt payload is too short");
        }
        byte[] keyBytes = MessageDigest.getInstance(SIGN_ALGORITHM)
                .digest(encryptKey.getBytes(StandardCharsets.UTF_8));
        byte[] iv = Arrays.copyOfRange(encrypted, 0, IV_LENGTH_BYTES);
        byte[] cipherText = Arrays.copyOfRange(encrypted, IV_LENGTH_BYTES, encrypted.length);
        Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv));
        return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
    }

    private static String sha256Hex(String content) {
        try {
            byte[] digest = MessageDigest.getInstance(SIGN_ALGORITHM)
                    .digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
