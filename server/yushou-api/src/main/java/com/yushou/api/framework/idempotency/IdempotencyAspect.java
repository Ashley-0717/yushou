package com.yushou.api.framework.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindingResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/**
 * {@link Idempotent} 切面实现：校验 Idempotency-Key、请求指纹、Redis 响应快照与处理中互斥锁。
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class IdempotencyAspect {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotency-Replayed";

    private static final String KEY_PREFIX = "yushou:idem:";
    private static final String LOCK_PREFIX = "yushou:idem:lock:";
    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z0-9_-]{16,64}");

    private final IdempotencyStore store;
    private final ObjectMapper objectMapper;

    @Around("@annotation(idempotent)")
    @SuppressWarnings("unchecked")
    public Object around(ProceedingJoinPoint joinPoint, Idempotent idempotent) throws Throwable {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            // 非 Web 调用（内部调用 / 单测）不启用幂等
            return joinPoint.proceed();
        }
        HttpServletRequest request = attributes.getRequest();
        HttpServletResponse response = attributes.getResponse();

        String key = request.getHeader(HEADER);
        if (key == null || key.isBlank()) {
            throw BizException.of(ErrorCode.PARAM_MISSING, "Idempotency-Key header is required");
        }
        key = key.trim();
        if (!KEY_PATTERN.matcher(key).matches()) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "Idempotency-Key must be 16~64 chars of [A-Za-z0-9_-]");
        }

        String fingerprint = fingerprint(joinPoint, request);
        String idemKey = KEY_PREFIX + sha256(scope() + "|" + request.getMethod() + "|"
                + request.getRequestURI() + "|" + key);

        String existing = store.get(idemKey);
        if (existing != null) {
            IdempotencyRecord record = parseRecord(existing, idemKey);
            if (record != null) {
                if (!record.getFingerprint().equals(fingerprint)) {
                    throw BizException.of(ErrorCode.IDEMPOTENCY_CONFLICT,
                            "Idempotency-Key was already used with a different request payload");
                }
                if (response != null) {
                    response.setHeader(REPLAYED_HEADER, "true");
                }
                return replayResult(joinPoint, record);
            }
            log.warn("ignore corrupted idempotency record, keyHash={}", sha256(idemKey).substring(0, 16));
        }

        String lockKey = LOCK_PREFIX + sha256(idemKey);
        Duration lockTtl = Duration.ofSeconds(Math.max(1, idempotent.lockSeconds()));
        if (!store.tryLock(lockKey, lockTtl)) {
            throw BizException.of(ErrorCode.IDEMPOTENCY_CONFLICT,
                    "a request with the same Idempotency-Key is still being processed");
        }
        try {
            Object result = joinPoint.proceed();
            ApiResponse<?> body = null;
            int status = 200;
            if (result instanceof ApiResponse<?> responseBody) {
                body = responseBody;
            } else if (result instanceof ResponseEntity<?> entity
                    && entity.getBody() instanceof ApiResponse<?> responseBody) {
                // 202 等异步受理接口：缓存响应体与 HTTP 状态码
                body = responseBody;
                status = entity.getStatusCode().value();
            }
            if (body != null && ErrorCode.SUCCESS.getCode().equals(body.getErrorCode())) {
                IdempotencyRecord record = new IdempotencyRecord();
                record.setFingerprint(fingerprint);
                record.setResponse((ApiResponse<Object>) body);
                record.setStatus(status);
                try {
                    store.put(idemKey, objectMapper.writeValueAsString(record),
                            Duration.ofSeconds(Math.max(1, idempotent.ttlSeconds())));
                } catch (JsonProcessingException e) {
                    log.warn("failed to cache idempotent response, keyHash={}, error={}",
                            sha256(idemKey).substring(0, 16), e.getMessage());
                }
            }
            return result;
        } finally {
            store.unlock(lockKey);
        }
    }

    /** 重放首次响应：原方法声明返回 ResponseEntity 时按原状态码包装，否则直接返回响应体。 */
    private Object replayResult(ProceedingJoinPoint joinPoint, IdempotencyRecord record) {
        if (joinPoint.getSignature() instanceof MethodSignature signature
                && ResponseEntity.class.isAssignableFrom(signature.getReturnType())) {
            int status = record.getStatus() > 0 ? record.getStatus() : 200;
            return ResponseEntity.status(status).body(record.getResponse());
        }
        return record.getResponse();
    }

    private IdempotencyRecord parseRecord(String json, String idemKey) {
        try {
            return objectMapper.readValue(json, IdempotencyRecord.class);
        } catch (Exception e) {
            log.warn("failed to parse idempotent record, keyHash={}, error={}",
                    sha256(idemKey).substring(0, 16), e.getMessage());
            return null;
        }
    }

    private String scope() {
        UserPrincipal principal = AuthContext.get();
        return principal == null ? "anonymous" : principal.tenantId() + ":" + principal.userId();
    }

    private String fingerprint(ProceedingJoinPoint joinPoint, HttpServletRequest request) {
        List<Object> args = new ArrayList<>();
        for (Object arg : joinPoint.getArgs()) {
            if (arg instanceof ServletRequest || arg instanceof ServletResponse || arg instanceof BindingResult) {
                continue;
            }
            if (arg instanceof MultipartFile multipartFile) {
                // 文件参数用内容摘要参与指纹，避免把二进制流序列化进 JSON
                args.add("multipart:" + multipartFile.getOriginalFilename() + ":" + multipartFile.getSize()
                        + ":" + fileSha256(multipartFile));
                continue;
            }
            args.add(arg);
        }
        String payload;
        try {
            payload = objectMapper.writeValueAsString(args);
        } catch (JsonProcessingException e) {
            payload = String.valueOf(args);
        }
        String query = request.getQueryString() == null ? "" : request.getQueryString();
        return sha256(request.getMethod() + "\n" + request.getRequestURI() + "\n" + query + "\n" + payload);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static String fileSha256(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            return "unreadable";
        }
    }

    /** 存储在 Redis 中的幂等记录（JSON）。 */
    public static class IdempotencyRecord {

        private String fingerprint;
        private ApiResponse<Object> response;
        private int status = 200;

        public String getFingerprint() {
            return fingerprint;
        }

        public void setFingerprint(String fingerprint) {
            this.fingerprint = fingerprint;
        }

        public ApiResponse<Object> getResponse() {
            return response;
        }

        public void setResponse(ApiResponse<Object> response) {
            this.response = response;
        }

        public int getStatus() {
            return status;
        }

        public void setStatus(int status) {
            this.status = status;
        }
    }
}
