package com.yushou.api.storage.support;

import com.yushou.api.storage.config.StorageProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * 头像读取地址的签名与校验（接口设计文档 5.9 方案 A）。
 *
 * <p>签名载荷为 {@code avatar:{userId}:{fileId}:{expires}} 的 HMAC-SHA256（hex），
 * 复用 {@code yushou.storage.sign-secret} 作为密钥（未配置时进程内随机生成，与本地下载链接签名策略一致）。
 * 签名密钥不写日志、不落库；头像被清除或更换后，旧链接因 fileId 不再是当前头像而立即失效。</p>
 */
@Slf4j
@Component
public class AvatarUrlSigner {

    private static final String PURPOSE = "avatar";
    private static final String ALGORITHM = "HmacSHA256";
    private static final Pattern HEX_SIGNATURE = Pattern.compile("^[0-9a-f]{64}$");

    private final StorageProperties properties;
    private final byte[] signKey;

    public AvatarUrlSigner(StorageProperties properties) {
        this.properties = properties;
        String configured = properties.getSignSecret() == null ? "" : properties.getSignSecret().trim();
        if (configured.isEmpty()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.signKey = random;
            log.warn("STORAGE_SIGN_SECRET(yushou.storage.sign-secret) 未配置，头像签名使用进程内随机密钥，"
                    + "重启后已签发头像地址失效；生产请通过环境变量显式配置");
        } else {
            this.signKey = configured.getBytes(StandardCharsets.UTF_8);
        }
    }

    /** 生成当前时刻有效的同源头像签名地址（已配置 downloadBaseUrl 时带上前缀）。 */
    public String signUrl(long userId, long fileId) {
        long ttl = properties.getAvatarUrlTtlSeconds() > 0 ? properties.getAvatarUrlTtlSeconds() : 3600L;
        long expires = Instant.now().plusSeconds(ttl).getEpochSecond();
        String signature = sign(userId, fileId, expires);
        String base = properties.getDownloadBaseUrl() == null ? "" : properties.getDownloadBaseUrl().trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/api/users/" + userId + "/avatar?file=" + fileId
                + "&expires=" + expires + "&signature=" + signature;
    }

    /** 校验签名与有效期；过期、篡改或格式非法一律返回 false。 */
    public boolean verify(long userId, long fileId, long expires, String signature) {
        if (signature == null || !HEX_SIGNATURE.matcher(signature).matches()) {
            return false;
        }
        if (expires < Instant.now().getEpochSecond()) {
            return false;
        }
        String expected = sign(userId, fileId, expires);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }

    private String sign(long userId, long fileId, long expires) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(signKey, ALGORITHM));
            String payload = PURPOSE + ":" + userId + ":" + fileId + ":" + expires;
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("failed to sign avatar url", e);
        }
    }
}
